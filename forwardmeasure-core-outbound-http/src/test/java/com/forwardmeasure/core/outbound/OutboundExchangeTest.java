/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.core.outbound;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.core.outbound.OutboundFailure.Reason;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.function.Supplier;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;
import org.apache.hc.core5.http.io.entity.InputStreamEntity;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.http.io.support.ClassicRequestBuilder;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.net.URIAuthority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The rules of an exchange, each against a real server over TLS on this machine. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class OutboundExchangeTest {
  private static final String REGISTER = "register.example";
  private static final String FILES = "files.example";
  private static final String KEY = "k3y-that-must-not-leak";
  private static final OutboundTimeouts PATIENT =
      new OutboundTimeouts(Duration.ofSeconds(5), Duration.ofSeconds(20));
  private static final OutboundTimeouts BRISK =
      new OutboundTimeouts(Duration.ofSeconds(5), Duration.ofSeconds(2));

  @TempDir static Path keys;
  private static LocalServer.Identity identity;

  private final List<AutoCloseable> opened = new CopyOnWriteArrayList<>();
  private final List<LocalServer> servers = new CopyOnWriteArrayList<>();
  private final Recorded recorded = new Recorded();

  /** Keeps what was reported, in order, and fails when a test asks it to. */
  private static class Recorded implements ExchangeRecorder {
    final List<String> events = new CopyOnWriteArrayList<>();
    final AtomicReference<ReplyHead> last = new AtomicReference<>();
    volatile String failOn;

    private void note(String event, ReplyHead head) throws IOException {
      last.set(head);
      events.add(event + " " + head.status());
      if (event.equals(failOn)) throw new IOException("not saved");
    }

    @Override
    public void followingRedirect(ReplyHead redirect) throws IOException {
      note("following", redirect);
    }

    @Override
    public void redirectRefused(ReplyHead redirect) throws IOException {
      note("refused", redirect);
    }

    @Override
    public void answered(ReplyHead head) throws IOException {
      note("answered", head);
    }
  }

  @BeforeAll
  static void createIdentity() throws Exception {
    identity = LocalServer.Identity.forNames(keys, REGISTER, FILES);
  }

  @AfterEach
  void closeAll() throws Exception {
    for (AutoCloseable each : opened) each.close();
    for (LocalServer server : servers)
      assertEquals(List.of(), server.problems, "a script failed on the server");
  }

  private LocalServer server(LocalServer.Script script) throws IOException {
    var server = new LocalServer(identity.server(), script);
    opened.add(server);
    servers.add(server);
    return server;
  }

  /** This machine's address is allowed here only because the test names it. */
  private OutboundHttp http(OutboundTimeouts timeouts) {
    var here = new InetAddress[] {InetAddress.getLoopbackAddress()};
    var names =
        new VettingDnsResolver(
            OutboundAddressPolicy.permitting(List.of("127.0.0.0/8", "::1/128")),
            new FixedNames(Map.of(REGISTER, here, FILES, here)));
    var http = new OutboundHttp(timeouts, identity.client(), names, names);
    opened.add(0, http);
    return http;
  }

  private static OutboundOrigin origin(String host, LocalServer server) {
    return new OutboundOrigin("https", host, server.port());
  }

  private static OutboundDestination destination(LocalServer server, LocalServer... redirects) {
    return OutboundDestination.provider(
        origin(REGISTER, server),
        Set.copyOf(Arrays.stream(redirects).map(each -> origin(FILES, each)).toList()),
        "ForwardMeasure test@example.com",
        OutboundCredential.basicUserName(() -> KEY));
  }

  /** As a generated client builds it: an absolute address, and an empty body on a read. */
  private static ClassicRequestBuilder get(LocalServer server, String path) {
    return ClassicRequestBuilder.get("https://" + REGISTER + ":" + server.port() + path)
        .addHeader("Accept", "application/json")
        .addHeader("User-Agent", "OpenAPI-Generator")
        .setEntity(new StringEntity("", ContentType.APPLICATION_JSON));
  }

  @SuppressWarnings("deprecation")
  private static CloseableHttpResponse open(OutboundExchange exchange, ClassicHttpRequest request)
      throws IOException {
    // The overload that generated clients call.
    return exchange.client().execute(request);
  }

  private static OutboundFailure fails(OutboundExchange exchange, ClassicHttpRequest request) {
    return assertThrows(OutboundFailure.class, () -> open(exchange, request).close());
  }

  private static String ok(String body) {
    return "HTTP/1.1 200 OK\nContent-Type: text/plain\nContent-Length: "
        + body.length()
        + "\n\n"
        + body;
  }

  private static LocalServer.Script reply(String text) {
    return connection -> {
      connection.send(text);
      connection.readToEnd();
    };
  }

  // One request, once

  @Test
  void sendsOneRequestWithTheKeyAndNothingTheCallerDidNotNeedToSay() throws Exception {
    LocalServer server = server(reply(ok("found")));
    var exchange = http(PATIENT).exchange(destination(server), recorded);
    try (var response = open(exchange, get(server, "/company/1?q=a%20b").build())) {
      assertEquals(200, response.getCode());
      assertArrayEquals(
          "found".getBytes(StandardCharsets.US_ASCII),
          response.getEntity().getContent().readAllBytes());
    }
    List<String> lines = List.of(server.heads.get(0).split("\r\n"));
    assertEquals("GET /company/1?q=a%20b HTTP/1.1", lines.get(0));
    assertEquals(
        Set.of(
            "Host: register.example:" + server.port(),
            "Accept: application/json",
            "User-Agent: ForwardMeasure test@example.com",
            "Accept-Encoding: identity",
            "Connection: close",
            "Authorization: Basic "
                + java.util.Base64.getEncoder()
                    .encodeToString((KEY + ":").getBytes(StandardCharsets.UTF_8))),
        Set.copyOf(lines.subList(1, lines.size())));
    assertEquals(List.of("answered 200"), recorded.events);
    assertEquals(LocalServer.End.CLOSED, server.awaitEnd(), "a complete reply closes gently");
  }

  @Test
  void aSecondCallIsRefusedWhateverTheFirstDid() throws Exception {
    LocalServer server = server(LocalServer.Connection::drop);
    var exchange = http(PATIENT).exchange(destination(server), recorded);
    assertEquals(Reason.NO_ANSWER, fails(exchange, get(server, "/a").build()).reason());
    OutboundFailure again = fails(exchange, get(server, "/a").build());
    assertEquals(Reason.ALREADY_USED, again.reason());
    assertFalse(again.mayHaveBeenSent());
    assertEquals(1, server.connections());
  }

  @Test
  void theKeyIsReadForEachRequestAndAMissingOneSendsNothing() throws Exception {
    LocalServer server = server(reply(ok("")));
    var http = http(PATIENT);
    var key = new AtomicReference<>("first");
    var destination =
        OutboundDestination.provider(
            origin(REGISTER, server),
            Set.of(),
            "test",
            OutboundCredential.header("X-Key", key::get));
    open(http.exchange(destination, recorded), get(server, "/").build()).close();
    key.set("second");
    open(http.exchange(destination, recorded), get(server, "/").build()).close();
    assertTrue(server.heads.get(0).contains("X-Key: first\r\n"));
    assertTrue(server.heads.get(1).contains("X-Key: second\r\n"));
    for (String unusable : new String[] {null, " ", "a\r\nX-Other: b"}) {
      key.set(unusable);
      OutboundFailure failure =
          fails(http.exchange(destination, recorded), get(server, "/").build());
      assertEquals(Reason.CREDENTIAL_UNAVAILABLE, failure.reason());
      assertFalse(failure.mayHaveBeenSent());
    }
    assertEquals(2, server.connections());
  }

  // Only the approved destination

  @Test
  void anotherSchemeHostOrPortIsRefusedBeforeConnecting() throws Exception {
    LocalServer server = server(reply(ok("")));
    LocalServer other = server(reply(ok("")));
    var http = http(PATIENT);
    int port = server.port();
    for (String address :
        List.of(
            "http://register.example:" + port + "/",
            "https://files.example:" + port + "/",
            "https://register.example:" + other.port() + "/",
            "https://register.example/",
            "https://register.example.:" + port + "/",
            "https://127.0.0.1:" + port + "/")) {
      OutboundFailure failure =
          fails(
              http.exchange(destination(server), recorded),
              ClassicRequestBuilder.get(address).build());
      assertEquals(Reason.REQUEST_NOT_ALLOWED, failure.reason(), address);
      assertFalse(failure.mayHaveBeenSent());
    }
    assertEquals(0, server.connections() + other.connections());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Authorization",
        "authorization",
        "Cookie",
        "Proxy-Authorization",
        "Host",
        "Connection",
        "Upgrade",
        "Transfer-Encoding",
        "Content-Length",
        "Expect"
      })
  void theCallerCannotSetAnIdentityOrSteerTheConnection(String name) throws Exception {
    LocalServer server = server(reply(ok("")));
    OutboundFailure failure =
        fails(
            http(PATIENT).exchange(destination(server), recorded),
            get(server, "/").addHeader(name, "x").build());
    assertEquals(Reason.REQUEST_NOT_ALLOWED, failure.reason());
    assertEquals(0, server.connections());
  }

  /** Each would let a caller write request lines or headers of its own, or open a tunnel. */
  @Test
  void aRequestThatIsNotPlainlyOneIsRefusedBeforeConnecting() throws Exception {
    LocalServer server = server(reply(ok("")));
    var withKeyHeader =
        OutboundDestination.provider(
            origin(REGISTER, server),
            Set.of(),
            "test",
            OutboundCredential.header("X-Key", () -> KEY));
    var http = http(PATIENT);
    var bad = new ArrayList<ClassicHttpRequest>();
    for (String method : List.of("CONNECT", "TRACE", "GET /x HTTP/1.1\r\nHost: a", "G\u00c9T", ""))
      bad.add(plain(method, server, "/"));
    for (String path :
        List.of("/a b", "/a\r\nX: y", "/a#part", "relative", "*", "/caf\u00e9", "/a\u007f"))
      bad.add(plain("GET", server, path));
    for (var header :
        List.of(
            new BasicHeader("X-A", "b\r\nX-C: d"),
            new BasicHeader("X-A", "caf\u00e9"),
            new BasicHeader("X-A\r\nX-C", "d"),
            new BasicHeader("X A", "d"),
            new BasicHeader("X-A", null),
            new BasicHeader("x-key", "the caller's own"))) {
      var request = plain("GET", server, "/");
      request.addHeader(header);
      bad.add(request);
    }
    var nowhere = plain("GET", server, "/");
    nowhere.setAuthority(null);
    bad.add(nowhere);
    var schemeless = plain("GET", server, "/");
    schemeless.setScheme(null);
    bad.add(schemeless);
    var named = plain("GET", server, "/");
    named.setAuthority(new URIAuthority("user", REGISTER, server.port()));
    bad.add(named);
    for (ClassicHttpRequest request : bad) {
      var failure =
          assertThrows(
              OutboundFailure.class,
              () ->
                  http.exchange(withKeyHeader, recorded)
                      .client()
                      .executeOpen(new HttpHost("https", REGISTER), request, null),
              request.toString());
      assertEquals(Reason.REQUEST_NOT_ALLOWED, failure.reason(), request.toString());
    }
    assertEquals(0, server.connections());
  }

  private static BasicClassicHttpRequest plain(String method, LocalServer server, String path) {
    return new BasicClassicHttpRequest(
        method, "https", new URIAuthority(REGISTER, server.port()), path);
  }

  /** Its own type goes with a body, and a request without a path asks for the root. */
  @Test
  void aBodyIsSentWithItsTypeAndAnEmptyPathIsTheRoot() throws Exception {
    var body = new CompletableFuture<String>();
    LocalServer server =
        server(
            connection -> {
              body.complete(new String(connection.in.readNBytes(7), StandardCharsets.UTF_8));
              reply(ok("")).run(connection);
            });
    var post = plain("POST", server, "");
    post.addHeader("Accept-Encoding", "gzip");
    post.setEntity(new StringEntity("{\"a\":1}", ContentType.APPLICATION_JSON));
    open(http(PATIENT).exchange(destination(server), recorded), post).close();
    assertEquals("{\"a\":1}", body.get(20, TimeUnit.SECONDS));
    String head = server.heads.get(0);
    assertTrue(head.startsWith("POST / HTTP/1.1\r\n"), head);
    assertTrue(head.contains("Content-Type: application/json"), head);
    assertTrue(head.contains("Content-Length: 7\r\n"), head);
    assertTrue(head.contains("Accept-Encoding: gzip\r\n"), head);
  }

  @Test
  void aPrivateAddressIsRefusedBeforeConnecting() throws Exception {
    LocalServer server = server(reply(ok("")));
    var names =
        new VettingDnsResolver(
            OutboundAddressPolicy.publicOnly(),
            new FixedNames(Map.of(REGISTER, new InetAddress[] {InetAddress.getLoopbackAddress()})));
    try (var http = new OutboundHttp(PATIENT, identity.client(), names, names)) {
      OutboundFailure failure =
          fails(http.exchange(destination(server), recorded), get(server, "/").build());
      assertEquals(Reason.ADDRESS_REFUSED, failure.reason());
      assertFalse(failure.mayHaveBeenSent());
    }
    assertEquals(0, server.connections());
  }

  /** The public constructor, as the gateway uses it, must not reach this machine either way. */
  @Test
  void theShippedRulesNeverReachThisMachine() throws Exception {
    LocalServer server = server(reply(ok("")));
    try (var http = new OutboundHttp(PATIENT)) {
      var internal =
          OutboundDestination.internal(
              new OutboundOrigin("http", "localhost", server.port()), "test");
      var provider =
          OutboundDestination.provider(
              new OutboundOrigin("https", "localhost", server.port()), Set.of(), "test", null);
      assertEquals(
          Reason.ADDRESS_REFUSED,
          fails(
                  http.exchange(internal, recorded),
                  ClassicRequestBuilder.get("http://localhost:" + server.port() + "/").build())
              .reason());
      assertEquals(
          Reason.ADDRESS_REFUSED,
          fails(
                  http.exchange(provider, recorded),
                  ClassicRequestBuilder.get("https://localhost:" + server.port() + "/").build())
              .reason());
    }
    assertEquals(0, server.connections());
  }

  @Test
  void aCertificateThatIsUntrustedOrForAnotherNameSendsNothing() throws Exception {
    LocalServer server = server(reply(ok("")));
    var stranger = LocalServer.Identity.forNames(keys, "other.example");
    var here = new InetAddress[] {InetAddress.getLoopbackAddress()};
    var names = new FixedNames(Map.of(REGISTER, here, "unnamed.example", here));
    try (var distrusting = new OutboundHttp(PATIENT, stranger.client(), names, names);
        var trusting = new OutboundHttp(PATIENT, identity.client(), names, names)) {
      OutboundFailure untrusted =
          fails(distrusting.exchange(destination(server), recorded), get(server, "/").build());
      assertEquals(Reason.TLS_FAILED, untrusted.reason());
      assertFalse(untrusted.mayHaveBeenSent());
      var unnamed =
          OutboundDestination.provider(origin("unnamed.example", server), Set.of(), "test", null);
      OutboundFailure misnamed =
          fails(
              trusting.exchange(unnamed, recorded),
              ClassicRequestBuilder.get("https://unnamed.example:" + server.port() + "/").build());
      assertEquals(Reason.TLS_FAILED, misnamed.reason());
      assertFalse(misnamed.mayHaveBeenSent());
    }
    assertEquals(List.of(), server.heads);
  }

  @Test
  void aProxySetForTheWholeJvmIsNotUsed() throws Exception {
    LocalServer server = server(reply(ok("direct")));
    try (var proxy = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
      // Set as a selector: Java ignores the proxy properties for this machine's own addresses.
      ProxySelector before = ProxySelector.getDefault();
      ProxySelector.setDefault(
          new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
              return List.of(new Proxy(Proxy.Type.SOCKS, proxy.getLocalSocketAddress()));
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException failure) {}
          });
      try (var response =
          open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build())) {
        assertEquals(200, response.getCode());
      } finally {
        ProxySelector.setDefault(before);
      }
    }
  }

  @Test
  void anInternalServiceMayUsePlainHttp() throws Exception {
    var server = new LocalServer(null, reply(ok("inside")));
    opened.add(server);
    var internal =
        OutboundDestination.internal(new OutboundOrigin("http", REGISTER, server.port()), "test");
    try (var response =
        open(
            http(PATIENT).exchange(internal, recorded),
            ClassicRequestBuilder.get("http://register.example:" + server.port() + "/").build())) {
      assertEquals("inside", new String(response.getEntity().getContent().readAllBytes()));
    }
    assertFalse(server.heads.get(0).contains("Authorization"));
    assertEquals(LocalServer.End.CLOSED, server.awaitEnd());
  }

  // Redirects

  private static String redirect(int status, String... locations) {
    var text = new StringBuilder("HTTP/1.1 " + status + " Redirect\nContent-Length: 0\n");
    for (String location : locations) text.append("Location: ").append(location).append("\n");
    return text.append("\n").toString();
  }

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 303, 307, 308})
  void anAllowedRedirectIsFollowedOnceWithoutTheKey(int status) throws Exception {
    var connectionsWhenSaved = new AtomicReference<Integer>();
    LocalServer files = server(reply(ok("document")));
    LocalServer register =
        server(
            connection ->
                reply(
                        redirect(
                            status, "https://files.example:" + files.port() + "/d/1?X-Sig=a%2Fb"))
                    .run(connection));
    var recorder =
        new Recorded() {
          @Override
          public void followingRedirect(ReplyHead redirect) throws IOException {
            connectionsWhenSaved.set(files.connections());
            super.followingRedirect(redirect);
          }
        };
    var exchange = http(PATIENT).exchange(destination(register, files), recorder);
    try (var response =
        open(exchange, get(register, "/document").addHeader("X-Trace", "case-7").build())) {
      assertEquals("document", new String(response.getEntity().getContent().readAllBytes()));
    }
    assertEquals(0, connectionsWhenSaved.get(), "saved before connecting to the second host");
    assertEquals(List.of("following " + status, "answered 200"), recorder.events);
    String second = files.heads.get(0);
    assertTrue(second.startsWith("GET /d/1?X-Sig=a%2Fb HTTP/1.1\r\n"), second);
    assertTrue(second.contains("Host: files.example:" + files.port() + "\r\n"), second);
    assertTrue(second.contains("Accept: application/json\r\n"), second);
    assertFalse(second.toLowerCase().contains("authorization"), second);
    assertFalse(second.contains("X-Trace"), second);
  }

  @Test
  void anyOtherRedirectStopsThere() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer elsewhere = server(reply(ok("")));
    var location = new AtomicReference<String[]>();
    LocalServer register =
        server(connection -> reply(redirect(302, location.get())).run(connection));
    String allowed = "https://files.example:" + files.port() + "/";
    var http = http(PATIENT);
    for (String[] target :
        new String[][] {
          {},
          {allowed, allowed},
          {"http://files.example:" + files.port() + "/"},
          {"https://files.example:" + elsewhere.port() + "/"},
          {"https://register.example:" + files.port() + "/"},
          {"https://user@files.example:" + files.port() + "/"},
          {"https://127.0.0.1:" + files.port() + "/"},
          {"/elsewhere"},
          {"//files.example/"},
          {"not a url"}
        }) {
      location.set(target);
      recorded.events.clear();
      OutboundFailure failure =
          fails(http.exchange(destination(register, files), recorded), get(register, "/").build());
      assertEquals(Reason.REDIRECT_REFUSED, failure.reason(), Arrays.toString(target));
      assertTrue(failure.answered());
      assertEquals(1, failure.request());
      assertEquals(List.of("refused 302"), recorded.events);
    }
    assertEquals(0, files.connections() + elsewhere.connections());
  }

  /** The part that arrived is a whole address of its own, and not the one that was meant. */
  @Test
  void aRedirectWhoseAddressBrokeOffIsNotFollowed() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer register =
        server(
            connection -> {
              connection.send(
                  "HTTP/1.1 302 Found\nLocation: https://files.example:" + files.port() + "/d/1");
              connection.drop();
            });
    OutboundFailure failure =
        fails(
            http(PATIENT).exchange(destination(register, files), recorded),
            get(register, "/").build());
    assertEquals(Reason.NO_ANSWER, failure.reason());
    assertEquals(List.of(), recorded.events);
    assertEquals(0, files.connections());
  }

  @Test
  void aCompleteReplyWithoutABodyClosesGently() throws Exception {
    LocalServer server = server(reply(ok("")));
    open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build()).close();
    assertEquals(LocalServer.End.CLOSED, server.awaitEnd());
  }

  /** Following it would send a write twice, or turn it into a read. */
  @Test
  void aRedirectOfAWriteIsNotFollowed() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer register =
        server(
            connection -> {
              connection.in.readNBytes(2);
              reply(redirect(307, "https://files.example:" + files.port() + "/")).run(connection);
            });
    var post =
        ClassicRequestBuilder.post("https://register.example:" + register.port() + "/")
            .setEntity(new StringEntity("{}", ContentType.APPLICATION_JSON))
            .build();
    assertEquals(
        Reason.REDIRECT_REFUSED,
        fails(http(PATIENT).exchange(destination(register, files), recorded), post).reason());
    assertEquals(0, files.connections());
  }

  @Test
  void aSecondRedirectIsRefusedEvenToAnAllowedOrigin() throws Exception {
    var self = new AtomicReference<LocalServer>();
    LocalServer files =
        server(
            connection ->
                reply(redirect(302, "https://files.example:" + self.get().port() + "/again"))
                    .run(connection));
    self.set(files);
    LocalServer register =
        server(reply(redirect(302, "https://files.example:" + files.port() + "/")));
    OutboundFailure failure =
        fails(
            http(PATIENT).exchange(destination(register, files), recorded),
            get(register, "/").build());
    assertEquals(Reason.REDIRECT_REFUSED, failure.reason());
    assertEquals(2, failure.request());
    assertTrue(failure.answered());
    assertEquals(List.of("following 302", "refused 302"), recorded.events);
    assertEquals(1, files.connections());
  }

  @Test
  void aSecondRequestThatGetsNoAnswerSaysSo() throws Exception {
    LocalServer files = server(LocalServer.Connection::drop);
    LocalServer register =
        server(reply(redirect(302, "https://files.example:" + files.port() + "/")));
    OutboundFailure failure =
        fails(
            http(PATIENT).exchange(destination(register, files), recorded),
            get(register, "/").build());
    assertEquals(Reason.NO_ANSWER, failure.reason());
    assertEquals(2, failure.request());
    assertTrue(failure.mayHaveBeenSent());
    assertFalse(failure.answered());
  }

  // Saving comes first

  @Test
  void ifFollowingCannotBeSavedTheSecondHostIsNeverContacted() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer register =
        server(reply(redirect(302, "https://files.example:" + files.port() + "/")));
    recorded.failOn = "following";
    var exchange = http(PATIENT).exchange(destination(register, files), recorded);
    var thrown = assertThrows(IOException.class, () -> open(exchange, get(register, "/").build()));
    assertEquals("not saved", thrown.getMessage());
    assertEquals(0, files.connections());
  }

  @Test
  void ifTheAnswerCannotBeSavedNoBodyIsGivenAndTheConnectionIsReset() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\nContent-Length: 1000\n\npart");
              connection.readToEnd();
            });
    recorded.failOn = "answered";
    var exchange = http(PATIENT).exchange(destination(server), recorded);
    var thrown = assertThrows(IOException.class, () -> open(exchange, get(server, "/").build()));
    assertEquals("not saved", thrown.getMessage());
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
  }

  // Replies

  @ParameterizedTest
  @ValueSource(ints = {200, 304, 400, 401, 404, 429, 500, 503})
  void everyFinalStatusIsAnAnswerAndNotAFailure(int status) throws Exception {
    LocalServer server =
        server(
            reply(
                "HTTP/1.1 "
                    + status
                    + " Any\nRetry-After: 120\n"
                    + (status == 304 ? "\n" : "Content-Length: 4\n\nbody")));
    try (var response =
        open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build())) {
      assertEquals(status, response.getCode());
      if (status == 304) assertNull(response.getEntity());
      else assertEquals("body", new String(response.getEntity().getContent().readAllBytes()));
    }
    assertEquals(List.of("answered " + status), recorded.events);
    assertEquals("120", recorded.last.get().first("retry-after").orElseThrow());
  }

  @Test
  void interimRepliesAreNotTheAnswer() throws Exception {
    LocalServer server = server(reply("HTTP/1.1 103 Early Hints\nLink: </a>\n\n" + ok("real")));
    try (var response =
        open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build())) {
      assertEquals("real", new String(response.getEntity().getContent().readAllBytes()));
    }
    assertEquals(List.of("answered 200"), recorded.events);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "HTTP/1.1 101 Switching Protocols\n\n",
        "nonsense\n\n",
        "HTTP/1.1 200",
        "HTTP/1.1 200 OK\nContent-Type: te"
      })
  void somethingThatIsNotAReplyIsNoAnswer(String text) throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send(text);
              connection.drop();
            });
    OutboundFailure failure =
        fails(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build());
    assertEquals(Reason.NO_ANSWER, failure.reason());
    assertTrue(failure.mayHaveBeenSent());
    assertEquals(List.of(), recorded.events);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "HTTP/1.1 200 OK\nContent-Length: 1000\n\npart",
        "HTTP/1.1 200 OK\nTransfer-Encoding: chunked\n\n4\npart\n",
        "HTTP/1.1 200 OK\nTransfer-Encoding: chunked\n\nzz\npart\n",
        "HTTP/1.1 200 OK\nTransfer-Encoding: chunked\n\n4\npart\n0000",
        "HTTP/1.1 200 OK\nTransfer-Encoding: chunked\n\n4\npart\n0\n"
      })
  void aReplyThatBreaksOffIsNeverTakenForAWholeOne(String text) throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send(text);
              connection.drop();
            });
    var exchange = http(PATIENT).exchange(destination(server), recorded);
    try (var response = open(exchange, get(server, "/").build())) {
      var failure =
          assertThrows(
              OutboundFailure.class, () -> response.getEntity().getContent().readAllBytes());
      assertEquals(Reason.REPLY_BROKEN, failure.reason());
      assertTrue(failure.answered());
      assertThrows(
          OutboundFailure.class,
          () -> response.getEntity().getContent().read(),
          "a later read must not find a normal end");
    }
    assertTrue(recorded.last.get().framed());
  }

  /** Its end proves nothing, so whoever stores it must be told. */
  @Test
  void aReplyThatDoesNotSayWhereItEndsIsMarked() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\n\nperhaps all of it");
              connection.drop();
            });
    try (var response =
        open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build())) {
      assertEquals(
          "perhaps all of it", new String(response.getEntity().getContent().readAllBytes()));
    }
    assertFalse(recorded.last.get().framed());
  }

  /** Far more than is buffered anywhere, and the first part is read before the rest exists. */
  @Test
  void aVeryLargeReplyStreamsAsItArrives() throws Exception {
    long size = 512L * 1024 * 1024;
    var firstPartRead = new CountDownLatch(1);
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\nContent-Length: " + size + "\n\n");
              byte[] block = new byte[1024 * 1024];
              connection.out.write(block);
              connection.out.flush();
              assertTrue(firstPartRead.await(20, TimeUnit.SECONDS));
              for (long sent = block.length; sent < size; sent += block.length)
                connection.out.write(block);
              connection.out.flush();
              connection.readToEnd();
            });
    try (var response =
        open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build())) {
      InputStream body = response.getEntity().getContent();
      long count = body.readNBytes(1024 * 1024).length;
      firstPartRead.countDown();
      byte[] buffer = new byte[64 * 1024];
      for (int read; (read = body.read(buffer)) >= 0; ) count += read;
      assertEquals(size, count);
    }
  }

  // Silence, not time

  @Test
  void aSlowReplyThatKeepsArrivingIsNeverCutOff() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\nContent-Length: 12\n\n");
              for (int i = 0; i < 12; i++) {
                Thread.sleep(500);
                connection.send("x");
              }
              connection.readToEnd();
            });
    // Three times the silence period in all, and never silent that long.
    try (var response =
        open(http(BRISK).exchange(destination(server), recorded), get(server, "/").build())) {
      assertEquals(12, response.getEntity().getContent().readAllBytes().length);
    }
  }

  @Test
  void silenceBeforeTheAnswerIsALostConnectionAndResetsIt() throws Exception {
    LocalServer server = server(LocalServer.Connection::readToEnd);
    OutboundFailure failure =
        fails(http(BRISK).exchange(destination(server), recorded), get(server, "/").build());
    assertEquals(Reason.SILENT, failure.reason());
    assertTrue(failure.mayHaveBeenSent());
    assertFalse(failure.answered());
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
  }

  @Test
  void silenceInTheMiddleOfAReplyIsALostConnectionAndResetsIt() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\nContent-Length: 1000\n\npart");
              connection.readToEnd();
            });
    try (var response =
        open(http(BRISK).exchange(destination(server), recorded), get(server, "/").build())) {
      var failure =
          assertThrows(
              OutboundFailure.class, () -> response.getEntity().getContent().readAllBytes());
      assertEquals(Reason.SILENT, failure.reason());
      assertTrue(failure.answered());
    }
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
  }

  /**
   * The case the delivery assumption rests on: what the system had accepted but not sent is thrown
   * away, instead of arriving after we stopped counting.
   */
  @Test
  void aStalledRequestIsResetAndItsUnsentPartIsDiscarded() throws Exception {
    long size = 64L * 1024 * 1024;
    var gaveUp = new CountDownLatch(1);
    var arrived = new CompletableFuture<Long>();
    LocalServer server =
        server(
            connection -> {
              assertTrue(gaveUp.await(20, TimeUnit.SECONDS));
              arrived.complete(connection.readToEnd());
            });
    var post =
        ClassicRequestBuilder.post("https://register.example:" + server.port() + "/")
            .setEntity(
                new InputStreamEntity(
                    new java.io.ByteArrayInputStream(new byte[(int) size]),
                    size,
                    ContentType.APPLICATION_OCTET_STREAM))
            .build();
    OutboundFailure failure = fails(http(BRISK).exchange(destination(server), recorded), post);
    gaveUp.countDown();
    assertEquals(Reason.SILENT, failure.reason());
    assertTrue(failure.mayHaveBeenSent());
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
    assertTrue(arrived.get(20, TimeUnit.SECONDS) < size);
  }

  // Giving up

  @Test
  void anAbandonedReplyIsResetAndNotReadToItsEnd() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\nContent-Length: 1000000000\n\npart");
              connection.readToEnd();
            });
    var response =
        open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build());
    assertEquals('p', response.getEntity().getContent().read());
    response.close();
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
  }

  @Test
  void cancellingFromAnotherThreadStopsAWaitingCall() throws Exception {
    var received = new CountDownLatch(1);
    LocalServer server =
        server(
            connection -> {
              received.countDown();
              connection.readToEnd();
            });
    var exchange = http(PATIENT).exchange(destination(server), recorded);
    var failure = CompletableFuture.supplyAsync(() -> fails(exchange, get(server, "/").build()));
    assertTrue(received.await(20, TimeUnit.SECONDS));
    exchange.cancel();
    assertEquals(Reason.CANCELLED, failure.get(10, TimeUnit.SECONDS).reason());
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
  }

  @Test
  void closingTheTransportStopsWhatIsOpenAndRefusesWhatIsNew() throws Exception {
    var received = new CountDownLatch(1);
    LocalServer server =
        server(
            connection -> {
              received.countDown();
              connection.readToEnd();
            });
    var http = http(PATIENT);
    var exchange = http.exchange(destination(server), recorded);
    var failure = CompletableFuture.supplyAsync(() -> fails(exchange, get(server, "/").build()));
    assertTrue(received.await(20, TimeUnit.SECONDS));
    http.close();
    assertEquals(Reason.CANCELLED, failure.get(10, TimeUnit.SECONDS).reason());
    assertThrows(IllegalStateException.class, () -> http.exchange(destination(server), recorded));
  }

  // What a failure says

  @Test
  void aRefusedConnectionAndAnUnknownNameSentNothing() throws Exception {
    LocalServer gone = server(reply(ok("")));
    var destination = destination(gone);
    var request = get(gone, "/").build();
    gone.close();
    OutboundFailure refused = fails(http(PATIENT).exchange(destination, recorded), request);
    assertEquals(Reason.CONNECT_FAILED, refused.reason());
    assertFalse(refused.mayHaveBeenSent());

    var unknown =
        OutboundDestination.provider(
            OutboundOrigin.parse("https://unknown.example"), Set.of(), "test", null);
    OutboundFailure unresolved =
        fails(
            http(PATIENT).exchange(unknown, recorded),
            ClassicRequestBuilder.get("https://unknown.example/").build());
    assertEquals(Reason.HOST_NOT_FOUND, unresolved.reason());
    assertFalse(unresolved.mayHaveBeenSent());
  }

  @Test
  void aFailureNamesNoHostPathKeyOrReply() throws Exception {
    LocalServer server = server(reply(redirect(302, "https://elsewhere.example/signed?token=abc")));
    LocalServer broken =
        server(
            connection -> {
              connection.send("HTTP/1.1 999999 Ms Private Person\n\n");
              connection.drop();
            });
    var http = http(PATIENT);
    for (LocalServer each : List.of(server, broken)) {
      OutboundFailure failure =
          fails(
              http.exchange(destination(each), recorded),
              get(each, "/search?q=Private+Person").build());
      assertNull(failure.getCause());
      var printed = new StringWriter();
      failure.printStackTrace(new PrintWriter(printed));
      for (String secret :
          List.of("register.example", "elsewhere", "token", "Person", "search", KEY, "127.0.0.1"))
        assertFalse(printed.toString().contains(secret), secret + " in " + printed);
    }
  }

  // Found in review

  @Test
  void aPathThatStartsWithTwoSlashesIsSentAsItIs() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer register =
        server(reply(redirect(302, "https://files.example:" + files.port() + "//bucket/d.pdf")));
    open(
            http(PATIENT).exchange(destination(register, files), recorded),
            get(register, "//a/b").build())
        .close();
    assertTrue(register.heads.get(0).startsWith("GET //a/b HTTP/1.1\r\n"));
    assertTrue(files.heads.get(0).startsWith("GET //bucket/d.pdf HTTP/1.1\r\n"));
  }

  /** The server keeps its side open even after we have closed ours, until we have read it all. */
  @Test
  void aCompleteReplyDoesNotWaitForTheServerToClose() throws Exception {
    var measured = new CountDownLatch(1);
    LocalServer server =
        server(
            connection -> {
              reply(ok("whole")).run(connection);
              // Longer than the silence period, so that waiting for this close would show.
              measured.await(40, TimeUnit.SECONDS);
            });
    var exchange = http(PATIENT).exchange(destination(server), recorded);
    try (var response = open(exchange, get(server, "/").build())) {
      long start = System.nanoTime();
      response.getEntity().getContent().readAllBytes();
      assertTrue(System.nanoTime() - start < PATIENT.silence().toNanos() / 2);
    } finally {
      measured.countDown();
    }
    assertEquals(LocalServer.End.CLOSED, server.awaitEnd());
  }

  /** One array, handed over in one call, that takes longer in all than the silence period. */
  @Test
  void aLargeUploadThatKeepsMovingIsNotSilent() throws Exception {
    int size = 48 * 1024 * 1024;
    LocalServer server =
        server(
            connection -> {
              for (int left = size; left > 0; ) {
                left -= connection.in.readNBytes(Math.min(left, 512 * 1024)).length;
                Thread.sleep(50);
              }
              reply(ok("stored")).run(connection);
            });
    var post =
        ClassicRequestBuilder.post("https://register.example:" + server.port() + "/")
            .setEntity(new byte[size], ContentType.APPLICATION_OCTET_STREAM)
            .build();
    try (var response = open(http(BRISK).exchange(destination(server), recorded), post)) {
      assertEquals("stored", new String(response.getEntity().getContent().readAllBytes()));
    }
  }

  @Test
  void manyHeadersAndLongOnesAreRead() throws Exception {
    var text = new StringBuilder("HTTP/1.1 200 OK\nContent-Length: 0\n");
    for (int i = 0; i < 150; i++) text.append("X-").append(i).append(": v\n");
    text.append("X-Long: ").append("a".repeat(20_000)).append("\n\n");
    LocalServer server = server(reply(text.toString()));
    open(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build()).close();
    assertEquals(152, recorded.last.get().headers().size());
    assertEquals(20_000, recorded.last.get().first("X-Long").orElseThrow().length());
  }

  /** Ended properly, a part of an upload would be acted on as the whole. */
  @Test
  void anUploadThatFailsHalfWayIsNotEndedAsIfWhole() throws Exception {
    var body = new CompletableFuture<String>();
    LocalServer server =
        server(
            connection -> {
              var arrived = new StringBuilder();
              try {
                for (int next; (next = connection.in.read()) >= 0; ) arrived.append((char) next);
              } catch (IOException reset) {
                arrived.append("[reset]");
              }
              body.complete(arrived.toString());
            });
    var failing =
        new InputStream() {
          private int given;

          @Override
          public int read() throws IOException {
            if (given++ < 20_000) return 'x';
            throw new IOException("the caller's stream failed");
          }
        };
    var post =
        ClassicRequestBuilder.post("https://register.example:" + server.port() + "/")
            .setEntity(new InputStreamEntity(failing, ContentType.APPLICATION_OCTET_STREAM))
            .build();
    OutboundFailure failure = fails(http(PATIENT).exchange(destination(server), recorded), post);
    assertTrue(failure.mayHaveBeenSent());
    assertFalse(failure.toString().contains("caller's stream"));
    String arrived = body.get(20, TimeUnit.SECONDS);
    assertTrue(arrived.endsWith("[reset]"));
    assertFalse(arrived.contains("\r\n0\r\n"));
  }

  @Test
  void anAnswerWhoseHeadersContradictEachOtherIsStillReported() throws Exception {
    LocalServer server =
        server(reply("HTTP/1.1 200 OK\nContent-Length: 4\nContent-Length: 5\n\nbody"));
    OutboundFailure failure =
        fails(http(PATIENT).exchange(destination(server), recorded), get(server, "/").build());
    assertEquals(Reason.REPLY_BROKEN, failure.reason());
    assertTrue(failure.answered());
    assertEquals(List.of("answered 200"), recorded.events);
  }

  @Test
  void headersAfterTheBodyAreRefused() throws Exception {
    LocalServer server = server(reply(ok("")));
    var body =
        new HttpEntityWrapper(new StringEntity("{}", ContentType.APPLICATION_JSON)) {
          @Override
          public Supplier<List<? extends Header>> getTrailers() {
            return () -> List.of(new BasicHeader("Authorization", "x"));
          }
        };
    var post =
        ClassicRequestBuilder.post("https://register.example:" + server.port() + "/")
            .setEntity(body)
            .build();
    assertEquals(
        Reason.REQUEST_NOT_ALLOWED,
        fails(http(PATIENT).exchange(destination(server), recorded), post).reason());
    assertEquals(0, server.connections());
  }

  @Test
  void aRedirectHostThatResolvesToAPrivateAddressIsRefused() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer register =
        server(reply(redirect(302, "https://files.example:" + files.port() + "/")));
    var names =
        new VettingDnsResolver(
            OutboundAddressPolicy.permitting(List.of("127.0.0.1/32", "::1/128")),
            new FixedNames(
                Map.of(
                    REGISTER,
                    new InetAddress[] {InetAddress.getLoopbackAddress()},
                    FILES,
                    new InetAddress[] {InetAddress.getByName("127.0.0.2")})));
    try (var http = new OutboundHttp(PATIENT, identity.client(), names, names)) {
      OutboundFailure failure =
          fails(http.exchange(destination(register, files), recorded), get(register, "/").build());
      assertEquals(Reason.ADDRESS_REFUSED, failure.reason());
      assertEquals(2, failure.request());
      assertFalse(failure.mayHaveBeenSent());
    }
    assertEquals(0, files.connections());
  }

  @Test
  void anInternalServiceCannotRedirect() throws Exception {
    var server = new LocalServer(null, connection -> reply(redirect(302, "/b")).run(connection));
    opened.add(server);
    var internal =
        OutboundDestination.internal(new OutboundOrigin("http", REGISTER, server.port()), "test");
    OutboundFailure failure =
        fails(
            http(PATIENT).exchange(internal, recorded),
            ClassicRequestBuilder.get("http://register.example:" + server.port() + "/a").build());
    assertEquals(Reason.REDIRECT_REFUSED, failure.reason());
    assertEquals(1, server.connections());
  }

  @Test
  void aHeadRequestHasNoBodyToWaitFor() throws Exception {
    LocalServer server = server(reply("HTTP/1.1 200 OK\nContent-Length: 1000\n\n"));
    var head =
        ClassicRequestBuilder.head("https://register.example:" + server.port() + "/").build();
    try (var response = open(http(PATIENT).exchange(destination(server), recorded), head)) {
      assertNull(response.getEntity());
    }
    assertEquals(LocalServer.End.CLOSED, server.awaitEnd());
  }

  /** Accepts connections and never speaks, so that TLS cannot be agreed. */
  @Test
  void silenceOrACancelWhileSecuringTheConnectionSendsNothing() throws Exception {
    try (var mute = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
      var destination =
          OutboundDestination.provider(
              new OutboundOrigin("https", REGISTER, mute.getLocalPort()), Set.of(), "test", null);
      var request =
          ClassicRequestBuilder.get("https://register.example:" + mute.getLocalPort() + "/");
      OutboundFailure silent = fails(http(BRISK).exchange(destination, recorded), request.build());
      assertEquals(Reason.SILENT, silent.reason());
      assertFalse(silent.mayHaveBeenSent());

      var exchange = http(PATIENT).exchange(destination, recorded);
      var cancelled = CompletableFuture.supplyAsync(() -> fails(exchange, request.build()));
      mute.accept().close();
      try (var second = mute.accept()) {
        assertTrue(second.getInputStream().read() >= 0, "the handshake has begun");
        exchange.cancel();
        OutboundFailure failure = cancelled.get(10, TimeUnit.SECONDS);
        assertEquals(Reason.CANCELLED, failure.reason());
        assertFalse(failure.mayHaveBeenSent());
      }
    }
  }

  @Test
  void aCancelWhileARedirectIsBeingSavedStopsBeforeTheSecondHost() throws Exception {
    LocalServer files = server(reply(ok("")));
    LocalServer register =
        server(reply(redirect(302, "https://files.example:" + files.port() + "/")));
    var exchange = new AtomicReference<OutboundExchange>();
    var recorder =
        new Recorded() {
          @Override
          public void followingRedirect(ReplyHead redirect) {
            exchange.get().cancel();
          }
        };
    exchange.set(http(PATIENT).exchange(destination(register, files), recorder));
    OutboundFailure failure = fails(exchange.get(), get(register, "/").build());
    assertEquals(Reason.CANCELLED, failure.reason());
    assertEquals(2, failure.request());
    assertFalse(failure.mayHaveBeenSent());
    assertEquals(0, files.connections());
  }

  /** Many at once: one exchange's trouble must not touch another's. */
  @Test
  void exchangesAreIndependent() throws Exception {
    LocalServer server =
        server(
            connection -> {
              if (connection.head.startsWith("GET /drop")) connection.drop();
              else reply(ok(connection.head.split(" ")[1])).run(connection);
            });
    var http = http(PATIENT);
    var calls = new CopyOnWriteArrayList<CompletableFuture<Void>>();
    try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < 200; i++) {
        String path = (i % 4 == 0 ? "/drop/" : "/keep/") + i;
        calls.add(
            CompletableFuture.runAsync(
                () -> {
                  try (var exchange = http.exchange(destination(server), new Recorded())) {
                    if (path.startsWith("/drop")) {
                      assertEquals(
                          Reason.NO_ANSWER, fails(exchange, get(server, path).build()).reason());
                      return;
                    }
                    try (var response = open(exchange, get(server, path).build())) {
                      assertEquals(
                          path, new String(response.getEntity().getContent().readAllBytes()));
                    }
                  } catch (IOException unexpected) {
                    throw new java.io.UncheckedIOException(unexpected);
                  }
                },
                threads));
      }
      CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).get(50, TimeUnit.SECONDS);
    }
    assertEquals(200, server.connections());
  }
}
