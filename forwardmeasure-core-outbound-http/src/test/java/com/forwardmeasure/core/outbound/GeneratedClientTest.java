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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.forwardmeasure.core.outbound.register.ApiClient;
import com.forwardmeasure.core.outbound.register.ApiException;
import com.forwardmeasure.core.outbound.register.api.DefaultApi;
import com.forwardmeasure.core.outbound.register.model.Officer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * A client generated from the platform's shared templates, sending through this module, as the
 * source gateway uses both: the raw method for any reply, the readers for a stored one, and the
 * existing methods as they always were.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class GeneratedClientTest {
  private static final String REGISTER = "register.example";
  private static final TypeReference<Officer> OFFICER = new TypeReference<>() {};

  @TempDir static Path keys;
  private static LocalServer.Identity identity;

  private final List<AutoCloseable> opened = new ArrayList<>();

  private static final ExchangeRecorder UNRECORDED =
      new ExchangeRecorder() {
        @Override
        public void followingRedirect(ReplyHead redirect) {}

        @Override
        public void redirectRefused(ReplyHead redirect) {}

        @Override
        public void answered(ReplyHead head) {}
      };

  @BeforeAll
  static void createIdentity() throws Exception {
    identity = LocalServer.Identity.forNames(keys, REGISTER);
  }

  @AfterEach
  void closeAll() throws Exception {
    for (AutoCloseable each : opened) each.close();
  }

  private LocalServer server(LocalServer.Script script) throws IOException {
    var server = new LocalServer(identity.server(), script);
    opened.add(server);
    return server;
  }

  /** One client for one request, as an exchange allows. */
  private DefaultApi api(LocalServer server) {
    var here = new InetAddress[] {InetAddress.getLoopbackAddress()};
    var names = new FixedNames(Map.of(REGISTER, here));
    var http =
        new OutboundHttp(
            new OutboundTimeouts(Duration.ofSeconds(5), Duration.ofSeconds(20)),
            identity.client(),
            names,
            names);
    opened.add(0, http);
    var exchange =
        http.exchange(
            OutboundDestination.provider(
                new OutboundOrigin("https", REGISTER, server.port()), Set.of(), "test", null),
            UNRECORDED);
    return new DefaultApi(
        new ApiClient(exchange.client()).setBasePath("https://register.example:" + server.port()));
  }

  private static LocalServer.Script reply(int status, String type, String body) {
    return connection -> {
      connection.send(
          "HTTP/1.1 "
              + status
              + " Any\nX-Ratelimit-Remain: 7\nContent-Type: "
              + type
              + "\nContent-Length: "
              + body.length()
              + "\n\n"
              + body);
      connection.readToEnd();
    };
  }

  private static InputStream stored(String json) {
    return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
  }

  /** Read into memory first, the reply could not be returned before the server had sent it all. */
  @Test
  void aRawReplyIsReturnedBeforeItsBodyHasArrived() throws Exception {
    long size = 256L * 1024 * 1024;
    for (String status : List.of("200 OK", "503 Unavailable")) {
      var returned = new CountDownLatch(1);
      LocalServer server =
          server(
              connection -> {
                connection.send(
                    "HTTP/1.1 "
                        + status
                        + "\nContent-Type: application/json\nContent-Length: "
                        + size
                        + "\n\n");
                if (!returned.await(20, TimeUnit.SECONDS)) return;
                byte[] block = new byte[1024 * 1024];
                for (long sent = 0; sent < size; sent += block.length) connection.out.write(block);
                connection.out.flush();
                connection.readToEnd();
              });
      try (var raw = api(server).listOfficersRaw("1", null, Map.of())) {
        returned.countDown();
        assertEquals(Integer.parseInt(status.substring(0, 3)), raw.statusCode());
        assertEquals(size, raw.body().transferTo(java.io.OutputStream.nullOutputStream()));
      }
    }
  }

  @Test
  void aRawErrorIsAReplyWithItsHeadersAndBody() throws Exception {
    LocalServer server = server(reply(429, "text/html", "<p>slow down</p>"));
    try (var raw = api(server).listOfficersRaw("1", null, Map.of())) {
      assertEquals(429, raw.statusCode());
      assertEquals(List.of("7"), raw.headers().get("X-Ratelimit-Remain"));
      assertEquals("<p>slow down</p>", new String(raw.body().readAllBytes()));
    }
  }

  @Test
  void aRawBinaryReplyIsItsBytes() throws Exception {
    LocalServer server = server(reply(200, "application/pdf", "%PDF-1.7"));
    try (var raw = api(server).getDocumentRaw("d", Map.of())) {
      assertEquals("%PDF-1.7", new String(raw.body().readAllBytes()));
    }
  }

  @Test
  void aRawReplyWithoutABodyHasAnEmptyOne() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.in.readNBytes(12);
              connection.send("HTTP/1.1 204 None\n\n");
              connection.readToEnd();
            });
    try (var raw = api(server).watchRaw(new Officer().name("A"), Map.of())) {
      assertEquals(204, raw.statusCode());
      assertEquals(-1, raw.body().read());
    }
  }

  @Test
  void closingARawReplyDoesNotReadTheRest() throws Exception {
    LocalServer server =
        server(
            connection -> {
              connection.send("HTTP/1.1 200 OK\nContent-Length: 1000000000\n\npart");
              connection.readToEnd();
            });
    api(server).listOfficersRaw("1", null, Map.of()).close();
    assertEquals(LocalServer.End.RESET, server.awaitEnd());
  }

  /**
   * The client every other caller uses, whose own close reads a reply to its end, for ever if the
   * server stops sending. On a thread of its own, because an interrupt does not end such a read.
   */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void closingARawReplyOfTheDefaultClientDoesNotReadTheRest() throws Exception {
    var server =
        new LocalServer(
            null,
            connection -> {
              if (connection.head.contains("/rest/")) {
                reply(200, "application/json", "{}").run(connection);
                return;
              }
              connection.send("HTTP/1.1 200 OK\nContent-Length: 1000000000\n\npart");
              connection.readToEnd();
            });
    opened.add(server);
    var client = new ApiClient().setBasePath("http://127.0.0.1:" + server.port());
    opened.add(0, client.getHttpClient());
    var api = new DefaultApi(client);
    api.listOfficersRaw("1", null, Map.of()).close();
    // The rest is never sent, so the connection ends only if the client gives it up.
    server.awaitEnd();
    assertEquals(200, statusOf(api.listOfficersRaw("rest", null, Map.of())));
  }

  private static int statusOf(ApiClient.RawResponse raw) throws IOException {
    try (raw) {
      raw.body().readAllBytes();
      return raw.statusCode();
    }
  }

  @Test
  void theRawMethodSendsWhatTheExistingOneSends() throws Exception {
    LocalServer server = server(reply(200, "application/json", "{}"));
    api(server).listOfficers("0 1/2", 35, Map.of("X-Extra", "e"));
    api(server).listOfficersRaw("0 1/2", 35, Map.of("X-Extra", "e")).close();
    assertEquals(2, server.heads.size());
    assertEquals(server.heads.get(0), server.heads.get(1));
    assertTrue(server.heads.get(0).contains("/officers?start_index=35 "), server.heads.get(0));
    assertTrue(server.heads.get(0).contains("X-Extra: e"));
  }

  @Test
  void theExistingMethodsBindAndFailAsBefore() throws Exception {
    LocalServer found =
        server(reply(200, "application/json", "{\"total\":1,\"items\":[{\"name\":\"A\"}]}"));
    assertEquals("A", api(found).listOfficers("1", null).getItems().get(0).getName());

    LocalServer missing = server(reply(404, "application/json", "{\"error\":\"none\"}"));
    var failure = assertThrows(ApiException.class, () -> api(missing).listOfficers("1", null));
    assertEquals(404, failure.getCode());
    assertEquals("{\"error\":\"none\"}", failure.getResponseBody());

    LocalServer document = server(reply(200, "application/pdf", "%PDF"));
    try (InputStream body = api(document).getDocument("d")) {
      assertEquals("%PDF", new String(body.readAllBytes()));
    }
  }

  @Test
  void aStoredReplyBindsToTheOperationsType() throws Exception {
    var api = new DefaultApi(new ApiClient());
    var officers =
        api.listOfficersRead(stored("{\"total\":2,\"items\":[{\"name\":\"A\"},{\"name\":\"B\"}]}"));
    assertEquals(2, officers.getTotal());
    assertEquals("B", officers.getItems().get(1).getName());
    assertThrows(
        IOException.class, () -> api.listOfficersRead(stored("{\"total\":2,\"items\":[{")));
  }

  /** Each element is given out before the rest of the document exists. */
  @Test
  void elementsAreReadOneByOne() throws Exception {
    var generated =
        new InputStream() {
          private byte[] now =
              "{\"kind\":{\"items\":[9]},\"items\":[".getBytes(StandardCharsets.UTF_8);
          private int at;
          private int made;

          @Override
          public int read() {
            if (at == now.length) {
              now = ("{\"name\":\"" + made++ + "\"},").getBytes(StandardCharsets.UTF_8);
              at = 0;
            }
            return now[at++];
          }

          @Override
          public int read(byte[] into, int offset, int length) {
            into[offset] = (byte) read();
            return 1;
          }
        };
    // The document never ends, so reading it whole would never return.
    try (var elements = new ApiClient().readElements(generated, "/items", OFFICER)) {
      for (int i = 0; i < 100_000; i++) assertEquals(String.valueOf(i), elements.next().getName());
      assertTrue(generated.made <= 100_002, "read ahead by " + (generated.made - 100_000));
    }
  }

  @Test
  void anEmptyCollectionIsNotAMissingOneAndABrokenOneFails() throws Exception {
    var client = new ApiClient();
    try (var none = client.readElements(stored("{\"items\":[]}"), "/items", OFFICER)) {
      assertFalse(none.hasNextValue());
    }
    for (String without : List.of("{}", "{\"items\":null}", "{\"items\":{\"name\":\"A\"}}", ""))
      assertThrows(
          IOException.class,
          () -> client.readElements(stored(without), "/items", OFFICER),
          without);
    try (var broken =
        client.readElements(stored("{\"items\":[{\"name\":\"A\"},{"), "/items", OFFICER)) {
      assertEquals("A", broken.nextValue().getName());
      assertThrows(IOException.class, broken::nextValue);
    }
    // Cut off between two elements, where no element is itself incomplete.
    try (var cut = client.readElements(stored("{\"items\":[{\"name\":\"A\"}"), "/items", OFFICER)) {
      assertEquals("A", cut.nextValue().getName());
      assertThrows(IOException.class, cut::hasNextValue);
    }
  }
}
