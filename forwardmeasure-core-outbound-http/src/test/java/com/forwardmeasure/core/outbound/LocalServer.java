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

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/**
 * A real server on this machine, over real sockets and TLS. It works on the socket itself, and not
 * through an HTTP server class, because the tests need to stall, break off, and see whether the
 * other side reset its connection or closed it: things an HTTP server hides.
 */
public final class LocalServer implements AutoCloseable {
  /** How a connection ended, as the server saw it. */
  public enum End {
    RESET,
    CLOSED
  }

  @FunctionalInterface
  public interface Script {
    void run(Connection connection) throws Exception;
  }

  /** One accepted connection, after its request's head was read. */
  public final class Connection {
    public final String head;
    public final InputStream in;
    public final OutputStream out;
    private final Socket socket;

    private Connection(Socket socket) throws IOException {
      this.socket = socket;
      this.in = socket.getInputStream();
      this.out = new BufferedOutputStream(socket.getOutputStream());
      this.head = readHead();
    }

    private String readHead() throws IOException {
      var bytes = new ByteArrayOutputStream();
      while (!bytes.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) {
        int next = in.read();
        if (next < 0) break;
        bytes.write(next);
      }
      return bytes.toString(StandardCharsets.ISO_8859_1);
    }

    public void send(String text) throws IOException {
      out.write(text.replace("\n", "\r\n").getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
    }

    /** Reads to the end of the connection; says how it ended and how much arrived. */
    public long readToEnd() {
      long count = 0;
      byte[] buffer = new byte[8192];
      try {
        for (int read; (read = in.read(buffer)) >= 0; ) count += read;
        end.complete(End.CLOSED);
      } catch (SocketException reset) {
        end.complete(String.valueOf(reset.getMessage()).contains("reset") ? End.RESET : End.CLOSED);
      } catch (IOException other) {
        end.completeExceptionally(other);
      }
      return count;
    }

    public void drop() throws IOException {
      socket.close();
    }
  }

  private final ServerSocket listener;
  private final SSLContext tls;
  private final Script script;
  private final List<Socket> sockets = new CopyOnWriteArrayList<>();
  public final List<String> heads = new CopyOnWriteArrayList<>();
  public final List<Throwable> problems = new CopyOnWriteArrayList<>();
  final CompletableFuture<End> end = new CompletableFuture<>();

  /**
   * @param tls the server's identity, or null for plain HTTP
   */
  public LocalServer(SSLContext tls, Script script) throws IOException {
    this.tls = tls;
    this.script = script;
    this.listener = new ServerSocket();
    // Small and fixed, so that how long an upload blocks does not depend on the kernel's tuning.
    this.listener.setReceiveBufferSize(256 * 1024);
    this.listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 300);
    Thread.ofVirtual().start(this::accept);
  }

  public int port() {
    return listener.getLocalPort();
  }

  /** Connections accepted, whether or not a request came over them. */
  public int connections() {
    return sockets.size();
  }

  public End awaitEnd() throws Exception {
    return end.get(20, TimeUnit.SECONDS);
  }

  private void accept() {
    while (!listener.isClosed()) {
      try {
        Socket socket = listener.accept();
        sockets.add(socket);
        Thread.ofVirtual().start(() -> serve(socket));
      } catch (IOException closing) {
        return;
      }
    }
  }

  private void serve(Socket accepted) {
    Connection connection;
    try {
      Socket socket = accepted;
      if (tls != null) {
        SSLSocket secured =
            (SSLSocket) tls.getSocketFactory().createSocket(accepted, null, port(), true);
        secured.setUseClientMode(false);
        secured.startHandshake();
        socket = secured;
      }
      connection = new Connection(socket);
    } catch (IOException noRequest) {
      // A client that refuses the certificate, or goes away, sends no request.
      return;
    }
    if (connection.head.isEmpty()) return;
    heads.add(connection.head);
    try (Socket closing = connection.socket) {
      script.run(connection);
    } catch (Throwable problem) {
      problems.add(problem);
    }
  }

  @Override
  public void close() throws IOException {
    listener.close();
    for (Socket socket : sockets) socket.close();
  }

  /**
   * A new identity for {@code names}, made by this JDK's own tool, and a client's trust in it. Made
   * for each run, so that no private key is kept in the repository.
   */
  public record Identity(SSLContext server, SSLContext client) {
    public static Identity forNames(Path directory, String... names) throws Exception {
      Path file = directory.resolve("identity-" + names[0] + ".p12");
      String password = "changeit";
      Process tool =
          new ProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                  "-genkeypair",
                  "-alias",
                  "server",
                  "-keyalg",
                  "EC",
                  "-groupname",
                  "secp256r1",
                  "-dname",
                  "CN=test",
                  "-validity",
                  "2",
                  "-ext",
                  "san=dns:" + String.join(",dns:", names),
                  "-storetype",
                  "PKCS12",
                  "-keystore",
                  file.toString(),
                  "-storepass",
                  password)
              .redirectErrorStream(true)
              .start();
      String said = new String(tool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      if (tool.waitFor() != 0) throw new IllegalStateException("keytool failed: " + said);
      KeyStore store = KeyStore.getInstance("PKCS12");
      try (InputStream in = Files.newInputStream(file)) {
        store.load(in, password.toCharArray());
      }
      var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      keys.init(store, password.toCharArray());
      SSLContext server = SSLContext.getInstance("TLS");
      server.init(keys.getKeyManagers(), null, null);
      KeyStore trusted = KeyStore.getInstance("PKCS12");
      trusted.load(null, null);
      trusted.setCertificateEntry("server", store.getCertificate("server"));
      var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      trust.init(trusted);
      SSLContext client = SSLContext.getInstance("TLS");
      client.init(null, trust.getTrustManagers(), null);
      return new Identity(server, client);
    }
  }
}
