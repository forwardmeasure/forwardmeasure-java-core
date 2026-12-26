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
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.ProtocolException;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection;
import org.apache.hc.core5.http.impl.io.DefaultHttpResponseParserFactory;
import org.apache.hc.core5.http.impl.io.SocketHolder;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;

/**
 * One connection that carries one request, and is never used again.
 *
 * <p>The HTTP library reads and writes the messages; the socket is held here. Its own client cannot
 * be used: it reads an abandoned reply to its end before closing, closes gently after some
 * failures, cannot say whether a request had begun to leave, and writes keys and addresses to its
 * debug log.
 *
 * <p>Whatever goes wrong, {@link #reset} closes the socket with a zero linger time: the system
 * discards what it has not sent and tells the other side at once. A gentle close would go on
 * sending after we had stopped counting. The linger time is zero from the start, because TLS closes
 * the socket itself after some errors. Only {@link #finish} closes gently.
 */
final class Wire {
  /** The largest piece written under one alarm: what TLS puts in one record. */
  private static final int PIECE = 16 * 1024;

  private final int number;
  private final OutboundTimeouts timeouts;
  private final ScheduledExecutorService watch;
  private final Messages connection = new Messages();

  /** The socket itself, below TLS. Guarded by this. */
  private Socket socket;

  /** Set once the connection may no longer be used. Guarded by this. */
  private boolean ended;

  /** Why we ended it ourselves, or null. Guarded by this. */
  private Reason endedBecause;

  private volatile boolean written;
  private volatile boolean answered;

  /** The other side has closed its half. */
  private volatile boolean drained;

  Wire(int number, OutboundTimeouts timeouts, ScheduledExecutorService watch) {
    this.number = number;
    this.timeouts = timeouts;
    this.watch = watch;
  }

  /** Connects to the first checked address that accepts, and secures the connection for https. */
  void connect(OutboundOrigin origin, DnsResolver resolver, SSLSocketFactory tls)
      throws OutboundFailure {
    Socket connected = open(addresses(origin, resolver));
    try {
      if (!origin.secure()) {
        connection.over(new WatchedSocket(connected));
        return;
      }
      // The certificate is checked against the origin's own name, whatever address answered.
      SSLSocket secured =
          (SSLSocket) tls.createSocket(connected, origin.host(), origin.port(), true);
      var parameters = secured.getSSLParameters();
      parameters.setEndpointIdentificationAlgorithm("HTTPS");
      secured.setSSLParameters(parameters);
      secured.startHandshake();
      connection.over(new WatchedSocket(secured, connected));
    } catch (IOException | RuntimeException failed) {
      throw failure(Reason.TLS_FAILED, failed);
    }
  }

  private List<InetSocketAddress> addresses(OutboundOrigin origin, DnsResolver resolver)
      throws OutboundFailure {
    try {
      return resolver.resolve(origin.host(), origin.port());
    } catch (RefusedAddressException refused) {
      throw failure(Reason.ADDRESS_REFUSED, null);
    } catch (UnknownHostException | RuntimeException unknown) {
      throw failure(Reason.HOST_NOT_FOUND, unknown);
    }
  }

  private Socket open(List<InetSocketAddress> addresses) throws OutboundFailure {
    IOException last = null;
    for (InetSocketAddress address : addresses) {
      // NO_PROXY: a proxy set for the whole JVM would connect somewhere we have not checked.
      Socket candidate = new Socket(Proxy.NO_PROXY);
      adopt(candidate);
      try {
        candidate.setSoLinger(true, 0);
        candidate.setTcpNoDelay(true);
        candidate.setSoTimeout(timeouts.silenceMillis());
        candidate.connect(address, timeouts.connectMillis());
        return candidate;
      } catch (IOException refused) {
        last = refused;
        abort(candidate);
      }
    }
    throw failure(Reason.CONNECT_FAILED, last);
  }

  private void adopt(Socket candidate) throws OutboundFailure {
    boolean late;
    synchronized (this) {
      late = ended;
      if (!late) socket = candidate;
    }
    if (late) {
      abort(candidate);
      throw failure(Reason.CANCELLED, null);
    }
  }

  /** Sends the request and waits for its final reply head. */
  ClassicHttpResponse send(ClassicHttpRequest request) throws OutboundFailure {
    try {
      connection.sendRequestHeader(request);
      if (request.getEntity() != null) {
        request.setEntity(new WholeOrReset(request.getEntity()));
        connection.sendRequestEntity(request);
      }
      connection.flush();
      ClassicHttpResponse reply;
      do {
        reply = connection.receiveResponseHeader();
        // The library takes headers that broke off for whole ones. 101 agrees to an upgrade, and
        // none was asked for.
        if (drained || reply.getCode() > 999 || reply.getCode() == 101)
          throw new ProtocolException("Not a reply to this request");
      } while (reply.getCode() < 200);
      answered = true;
      return reply;
    } catch (HttpException | IOException | RuntimeException failed) {
      throw failure(Reason.NO_ANSWER, failed);
    }
  }

  /** Gives the reply its body, as a stream that has yet to arrive. */
  void receiveBody(ClassicHttpResponse reply) throws OutboundFailure {
    try {
      connection.receiveResponseEntity(reply);
      if (reply.getEntity().getContentLength() == 0) finish();
      else reply.setEntity(new ReplyBody(reply.getEntity(), this));
    } catch (HttpException | IOException | RuntimeException failed) {
      throw failure(Reason.REPLY_BROKEN, failed);
    }
  }

  /** True once the other side has closed its half. */
  boolean drained() {
    return drained;
  }

  /** Resets the connection and says what happened, as this side knows it. */
  OutboundFailure failure(Reason otherwise, Throwable from) {
    Reason ours;
    synchronized (this) {
      ours = endedBecause;
    }
    Reason reason =
        ours != null
            ? ours
            : from instanceof SocketTimeoutException && otherwise != Reason.CONNECT_FAILED
                ? Reason.SILENT
                : otherwise;
    reset(reason);
    return OutboundFailure.of(reason, number, written, answered, from);
  }

  /**
   * Ends the connection at once and discards what was not sent. Safe from any thread, and twice.
   */
  void reset(Reason because) {
    Socket held;
    synchronized (this) {
      if (ended) return;
      ended = true;
      endedBecause = because;
      held = socket;
    }
    if (held != null) abort(held);
  }

  private static void abort(Socket socket) {
    try {
      socket.setSoLinger(true, 0);
    } catch (IOException alreadyClosed) {
      // Closed by the other side: there is nothing left to discard.
    }
    try {
      socket.close();
    } catch (IOException alreadyClosed) {
      // The socket is released either way.
    }
  }

  /**
   * Closes gently after a complete reply, without waiting. TLS's own close would wait for the other
   * side to close too, and both messages already said where they ended.
   */
  void finish() {
    Socket held;
    synchronized (this) {
      if (ended) return;
      ended = true;
      held = socket;
    }
    try (held) {
      held.setSoLinger(false, 0);
    } catch (IOException closing) {
      // The reply was complete; how the other side takes the close changes nothing.
    }
  }

  @FunctionalInterface
  private interface Transfer {
    void run() throws IOException;
  }

  /**
   * A socket's own timeout covers reading only. While something is written, an alarm resets the
   * connection if that one write makes no progress for the silence period.
   */
  private void watched(Transfer transfer) throws IOException {
    var alarm =
        watch.schedule(() -> reset(Reason.SILENT), timeouts.silenceMillis(), TimeUnit.MILLISECONDS);
    try {
      transfer.run();
    } finally {
      alarm.cancel(false);
    }
  }

  /**
   * The library ends a chunked body properly even when the caller's stream failed half way, and the
   * other side would act on a part as if it were the whole. The connection is reset first.
   */
  private final class WholeOrReset extends HttpEntityWrapper {
    WholeOrReset(HttpEntity body) {
      super(body);
    }

    @Override
    public void writeTo(OutputStream out) throws IOException {
      boolean whole = false;
      try {
        super.writeTo(out);
        whole = true;
      } finally {
        if (!whole) reset(null);
      }
    }
  }

  /** The library's reader and writer of messages, over a socket holder of ours. */
  private static final class Messages extends DefaultBHttpClientConnection {
    /** The library would refuse 100 header lines, or one of 8192 bytes, that a provider sent. */
    private static final Http1Config UNLIMITED =
        Http1Config.custom().setMaxHeaderCount(0).setMaxLineLength(0).build();

    Messages() {
      // The parser has a setting of its own and does not take the connection's.
      super(
          UNLIMITED, null, null, null, null, null, new DefaultHttpResponseParserFactory(UNLIMITED));
    }

    void over(SocketHolder holder) throws IOException {
      bind(holder);
    }
  }

  private final class WatchedSocket extends SocketHolder {
    WatchedSocket(Socket plain) {
      super(plain);
    }

    WatchedSocket(SSLSocket secured, Socket below) {
      super(secured, below);
    }

    @Override
    protected InputStream getInputStream(Socket from) throws IOException {
      return new FilterInputStream(super.getInputStream(from)) {
        @Override
        public int read() throws IOException {
          byte[] one = new byte[1];
          return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
          int count = in.read(buffer, offset, length);
          if (count < 0) drained = true;
          return count;
        }
      };
    }

    @Override
    protected OutputStream getOutputStream(Socket to) throws IOException {
      return new FilterOutputStream(super.getOutputStream(to)) {
        @Override
        public void write(int value) throws IOException {
          write(new byte[] {(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
          // Before the write: once it has begun, no one can say how much left.
          written = true;
          // In pieces, so that a large body that is moving slowly is not taken for a silent one.
          for (int sent = 0; sent < length; sent += PIECE) {
            int from = offset + sent;
            int count = Math.min(PIECE, length - sent);
            watched(() -> out.write(bytes, from, count));
          }
        }

        @Override
        public void flush() throws IOException {
          watched(out::flush);
        }
      };
    }
  }
}
