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

import com.forwardmeasure.core.outbound.OutboundFailure.Reason;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.apache.hc.core5.http.protocol.RequestContent;
import org.apache.hc.core5.io.CloseMode;

/**
 * One request to one destination. {@link #client} gives it to a generated client; the first call
 * sends the request, and any later one is refused, so nothing above this can send it twice.
 *
 * <p>Close it when done. Closing before the reply is complete resets the connection.
 */
public final class OutboundExchange implements AutoCloseable {
  private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);
  private static final Set<String> READS = Set.of("GET", "HEAD");
  private static final Set<String> NEVER = Set.of("CONNECT", "TRACE");

  private final OutboundHttp http;
  private final OutboundDestination destination;
  private final ExchangeRecorder recorder;
  private final CloseableHttpClient client = new SingleUse();

  /** Guarded by this. */
  private boolean used;

  /** Guarded by this. */
  private boolean cancelled;

  /** The connection in use. Guarded by this. */
  private Wire current;

  OutboundExchange(OutboundHttp http, OutboundDestination destination, ExchangeRecorder recorder) {
    this.http = http;
    this.destination = Objects.requireNonNull(destination, "destination");
    this.recorder = Objects.requireNonNull(recorder, "recorder");
  }

  /** The HTTP client for a generated client. It ignores cookies and settings in the context. */
  public CloseableHttpClient client() {
    return client;
  }

  /** Stops the exchange from any thread. A request that has begun to leave may still arrive. */
  public void cancel() {
    Wire open;
    synchronized (this) {
      cancelled = true;
      open = current;
    }
    if (open != null) open.reset(Reason.CANCELLED);
    http.ended(this);
  }

  @Override
  public void close() {
    cancel();
  }

  private final class SingleUse extends CloseableHttpClient {
    // Generated clients call the overloads that keep the response open; all of them come here.
    @Override
    protected CloseableHttpResponse doExecute(
        HttpHost target, ClassicHttpRequest request, HttpContext context) throws IOException {
      return CloseableHttpResponse.adapt(send(request));
    }

    @Override
    public void close() {
      cancel();
    }

    @Override
    public void close(CloseMode mode) {
      cancel();
    }
  }

  private ClassicHttpResponse send(ClassicHttpRequest given) throws IOException {
    synchronized (this) {
      if (used || cancelled) throw OutboundFailure.unsent(Reason.ALREADY_USED, null);
      used = true;
    }
    ClassicHttpRequest request = admitted(given);
    Wire wire = next(1);
    ClassicHttpResponse reply = transmit(wire, destination.origin(), request);
    ReplyHead head = head(request, reply);
    if (REDIRECTS.contains(head.status())) {
      Optional<URI> target = allowedTarget(request, head);
      // Its body is of no use, and the next request has a connection of its own.
      wire.reset(null);
      if (target.isEmpty()) throw refuseRedirect(1, head);
      recorder.followingRedirect(head);
      wire = next(2);
      reply = transmit(wire, OutboundOrigin.of(target.get()), afterRedirect(request, target.get()));
      head = head(request, reply);
      if (REDIRECTS.contains(head.status())) {
        wire.reset(null);
        throw refuseRedirect(2, head);
      }
    }
    boolean handedOver = false;
    try {
      recorder.answered(head);
      if (hasBody(request, head.status())) wire.receiveBody(reply);
      else wire.finish();
      handedOver = true;
      return reply;
    } finally {
      if (!handedOver) wire.reset(Reason.CANCELLED);
    }
  }

  private Wire next(int number) throws OutboundFailure {
    Wire wire = new Wire(number, http.timeouts(), http.watch());
    synchronized (this) {
      if (cancelled) throw OutboundFailure.of(Reason.CANCELLED, number, false, false, null);
      current = wire;
    }
    return wire;
  }

  private ClassicHttpResponse transmit(Wire wire, OutboundOrigin origin, ClassicHttpRequest request)
      throws OutboundFailure {
    wire.connect(origin, http.resolver(destination.internal()), http.tls());
    return wire.send(request);
  }

  private OutboundFailure refuseRedirect(int number, ReplyHead head) throws IOException {
    recorder.redirectRefused(head);
    return OutboundFailure.of(Reason.REDIRECT_REFUSED, number, true, true, null);
  }

  /** The request as it will be sent, built anew, or a refusal before anything is sent. */
  private ClassicHttpRequest admitted(ClassicHttpRequest given) throws OutboundFailure {
    String method = given.getMethod();
    String path = given.getPath() == null || given.getPath().isEmpty() ? "/" : given.getPath();
    if (!HeaderRules.isName(method)
        || NEVER.contains(method)
        || !HeaderRules.isPath(path)
        || !toTheDestination(given)) throw notAllowed(null);
    // Generated clients attach an empty body to every read; it is not sent.
    HttpEntity body =
        given.getEntity() != null && given.getEntity().getContentLength() == 0
            ? null
            : given.getEntity();
    // Trailers are headers sent after the body, where nothing below would check them.
    if (body != null && body.getTrailers() != null) throw notAllowed(null);
    Optional<OutboundCredential> credential = destination.credential();
    var request = request(method, path);
    for (Header header : given.getHeaders()) {
      String name = header.getName();
      if (!HeaderRules.isName(name)
          || !HeaderRules.isValue(header.getValue())
          || HeaderRules.refusedFromCaller(name)
          || credential.filter(key -> key.headerName().equalsIgnoreCase(name)).isPresent())
        throw notAllowed(null);
      if (name.equalsIgnoreCase("User-Agent")
          || (body == null && name.equalsIgnoreCase("Content-Type"))) continue;
      request.addHeader(name, header.getValue());
    }
    request.setEntity(body);
    complete(request, destination.origin());
    if (credential.isPresent()) {
      OutboundCredential.Header key = credential.get().read();
      request.setHeader(key.name(), key.value());
    }
    return request;
  }

  /** With the path exactly as given. Parsed as an address, "//a/b" would lose its first part. */
  private static BasicClassicHttpRequest request(String method, String path) {
    return new BasicClassicHttpRequest(method, null, null, path);
  }

  private boolean toTheDestination(ClassicHttpRequest given) {
    var authority = given.getAuthority();
    if (authority == null || given.getScheme() == null || authority.getUserInfo() != null)
      return false;
    try {
      return destination
          .origin()
          .equals(
              OutboundOrigin.of(given.getScheme(), authority.getHostName(), authority.getPort()));
    } catch (IllegalArgumentException notAnOrigin) {
      return false;
    }
  }

  /** What every request carries, whoever asked for it. */
  private void complete(BasicClassicHttpRequest request, OutboundOrigin origin)
      throws OutboundFailure {
    request.setHeader(
        "Host", origin.defaultPort() ? origin.host() : origin.host() + ":" + origin.port());
    request.setHeader("User-Agent", destination.userAgent());
    request.setHeader("Connection", "close");
    // The reply is stored as it arrives, so it is asked for as it is.
    if (!request.containsHeader("Accept-Encoding"))
      request.setHeader("Accept-Encoding", "identity");
    try {
      new RequestContent().process(request, request.getEntity(), HttpCoreContext.create());
    } catch (HttpException | IOException unusable) {
      throw notAllowed(unusable);
    }
  }

  private static OutboundFailure notAllowed(Throwable from) {
    return OutboundFailure.unsent(Reason.REQUEST_NOT_ALLOWED, from);
  }

  /** Where a redirect leads, if this destination allows following it there. */
  private Optional<URI> allowedTarget(ClassicHttpRequest request, ReplyHead redirect) {
    var locations =
        redirect.headers().stream()
            .filter(header -> header.name().equalsIgnoreCase("Location"))
            .toList();
    if (!READS.contains(request.getMethod()) || locations.size() != 1) return Optional.empty();
    try {
      URI target = new URI(locations.get(0).value().strip());
      if (!target.isAbsolute()) {
        // Java resolves "?page=2" against the wrong path.
        if (target.getRawPath().isEmpty()) return Optional.empty();
        OutboundOrigin from = destination.origin();
        target =
            new URI(from.scheme() + "://" + from.host() + ":" + from.port() + request.getPath())
                .resolve(target);
      }
      return HeaderRules.isPath(path(target))
              && destination.redirects().contains(OutboundOrigin.of(target))
          ? Optional.of(target)
          : Optional.empty();
    } catch (URISyntaxException | IllegalArgumentException unusable) {
      return Optional.empty();
    }
  }

  private static String path(URI target) {
    String path = target.getRawPath();
    return (path == null || path.isEmpty() ? "/" : path)
        + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery());
  }

  /**
   * Only what kind of answer is wanted goes with a redirect: no key, and nothing the caller set.
   */
  private ClassicHttpRequest afterRedirect(ClassicHttpRequest first, URI target)
      throws OutboundFailure {
    var request = request(first.getMethod(), path(target));
    for (Header accept : first.getHeaders("Accept")) request.addHeader("Accept", accept.getValue());
    complete(request, OutboundOrigin.of(target));
    return request;
  }

  private static boolean hasBody(ClassicHttpRequest request, int status) {
    return !request.getMethod().equals("HEAD") && status != 204 && status != 304;
  }

  /** From the headers alone, so that an answer is reported even if its body proves unreadable. */
  private static ReplyHead head(ClassicHttpRequest request, ClassicHttpResponse reply) {
    return new ReplyHead(
        reply.getCode(),
        Arrays.stream(reply.getHeaders())
            .map(header -> new ReplyHead.Header(header.getName(), header.getValue()))
            .toList(),
        !hasBody(request, reply.getCode())
            || reply.containsHeader("Content-Length")
            || reply.containsHeader("Transfer-Encoding"));
  }

  @Override
  public String toString() {
    return "OutboundExchange[" + destination + "]";
  }
}
