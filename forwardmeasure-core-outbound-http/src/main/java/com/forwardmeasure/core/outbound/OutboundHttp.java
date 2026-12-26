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

import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.apache.hc.client5.http.DnsResolver;

/**
 * The platform's way out to a provider: one request, to one approved destination, at most once.
 *
 * <ul>
 *   <li>Only the destination's own scheme, host and port, on addresses checked when connecting.
 *   <li>One redirect at most, only to a listed origin, without the key.
 *   <li>Nothing is ever sent again. Retrying is the caller's decision, as a new exchange.
 *   <li>A connection that fails or is abandoned is reset, not closed gently.
 *   <li>Nothing limits the time or size of a reply that keeps arriving.
 * </ul>
 *
 * <p>Connections are not kept for reuse. A kept connection that the other side has just closed
 * loses a request without saying whether it arrived, which a provider's limit then has to count.
 *
 * <p>Open one for the process and share it.
 */
public final class OutboundHttp implements AutoCloseable {
  private final OutboundTimeouts timeouts;
  private final SSLSocketFactory tls;
  private final DnsResolver outside;
  private final DnsResolver inside;
  private final ScheduledExecutorService watch;
  private final Set<OutboundExchange> open = ConcurrentHashMap.newKeySet();
  private volatile boolean closed;

  /** Trusts the certificate authorities that the JVM trusts. */
  public OutboundHttp(OutboundTimeouts timeouts) {
    this(
        timeouts,
        systemTrust(),
        new VettingDnsResolver(OutboundAddressPolicy.publicOnly()),
        new VettingDnsResolver(OutboundAddressPolicy.clusterService()));
  }

  OutboundHttp(
      OutboundTimeouts timeouts, SSLContext trust, DnsResolver outside, DnsResolver inside) {
    this.timeouts = Objects.requireNonNull(timeouts, "timeouts");
    this.tls = trust.getSocketFactory();
    this.outside = Objects.requireNonNull(outside, "outside");
    this.inside = Objects.requireNonNull(inside, "inside");
    var alarms =
        new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("outbound-http-silence").factory());
    // Almost every alarm is cancelled; it must not stay queued for the whole silence period.
    alarms.setRemoveOnCancelPolicy(true);
    this.watch = alarms;
  }

  private static SSLContext systemTrust() {
    try {
      return SSLContext.getDefault();
    } catch (NoSuchAlgorithmException unusable) {
      throw new IllegalStateException("The JVM has no usable TLS settings", unusable);
    }
  }

  /** Prepares one request. Nothing is sent until the exchange's client is called. */
  public OutboundExchange exchange(OutboundDestination destination, ExchangeRecorder recorder) {
    var exchange = new OutboundExchange(this, destination, recorder);
    open.add(exchange);
    // Checked after adding, so that close() either sees the exchange or is seen here.
    if (closed) {
      exchange.close();
      throw new IllegalStateException("Outbound HTTP is closed");
    }
    return exchange;
  }

  OutboundTimeouts timeouts() {
    return timeouts;
  }

  SSLSocketFactory tls() {
    return tls;
  }

  DnsResolver resolver(boolean internal) {
    return internal ? inside : outside;
  }

  ScheduledExecutorService watch() {
    return watch;
  }

  void ended(OutboundExchange exchange) {
    open.remove(exchange);
  }

  /** Resets every exchange still open. */
  @Override
  public void close() {
    closed = true;
    open.forEach(OutboundExchange::cancel);
    watch.shutdownNow();
  }
}
