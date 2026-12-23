/*
 * Licensed to the Apache Software Foundation (ASF) under one or more contributor license
 * agreements. See the NOTICE file distributed with this work for additional information regarding
 * copyright ownership. The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at https://www.apache.org/licenses/LICENSE-2.0 Unless required by applicable
 * law or agreed to in writing, software distributed under the License is distributed on an "AS IS"
 * BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 * for the specific language governing permissions and limitations under the License.
 */
package com.forwardmeasure.platform.micronaut.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Micronaut's Netty server closes a connection on which nothing was read or written for the idle
 * wait ({@link BodyIdleTimeout}); the platform keeps that close to the times the server waits for
 * the client (for a request, for more of a body, for the client to take the answer) and never lets
 * it end an answer the server is still working on. The server here is Micronaut's own, in the test
 * process, with a 1 s wait.
 */
class MicronautPendingAnswerTest {
  private static final String WAIT = "PT1S";

  private static EmbeddedServer start(Map<String, Object> extra) {
    Map<String, Object> properties = new HashMap<>();
    properties.put("micronaut.server.port", -1);
    properties.put("micronaut.server.host", "127.0.0.1");
    properties.put(SlowAnswers.ENABLED, true);
    properties.put(MicronautBodyIdleTimeoutTest.CONFIGURED, WAIT);
    properties.putAll(extra);
    return ApplicationContext.run(EmbeddedServer.class, properties);
  }

  /** Writes a GET of {@code path} on {@code socket}, keeping the connection open. */
  private static void get(Socket socket, String path) throws IOException {
    OutputStream out = socket.getOutputStream();
    out.write(
        ("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    out.flush();
  }

  /** The status and body length of the HTTP/1.1 answer {@code in} carries next, or null if cut. */
  private static int[] answer(InputStream in) throws IOException {
    StringBuilder head = new StringBuilder();
    while (!head.toString().endsWith("\r\n\r\n")) {
      int next = in.read();
      if (next < 0) return null;
      head.append((char) next);
    }
    String[] lines = head.toString().split("\r\n");
    int status = Integer.parseInt(lines[0].split(" ")[1]);
    long length = 0;
    for (String line : lines) {
      if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
        length = Long.parseLong(line.substring(line.indexOf(':') + 1).strip());
      }
    }
    int read = 0;
    byte[] buffer = new byte[8192];
    while (read < length) {
      int count = in.read(buffer, 0, (int) Math.min(buffer.length, length - read));
      if (count < 0) return new int[] {status, read};
      read += count;
    }
    return new int[] {status, read};
  }

  @Test
  void anAnswerThatTakesLongerThanTheWaitIsAnsweredInFull() throws Exception {
    try (EmbeddedServer server = start(Map.of());
        Socket socket = new Socket("127.0.0.1", server.getPort())) {
      socket.setSoTimeout(30_000);
      get(socket, "/v1/answers/slow?millis=3000");

      int[] answer = answer(socket.getInputStream());

      assertTrue(answer != null, "the server closed the connection before answering");
      assertEquals(200, answer[0]);
      assertEquals(SlowAnswers.ANSWER_BYTES, answer[1]);
    }
  }

  @Test
  void theConnectionStaysUsableForTheNextRequestAfterALongAnswer() throws Exception {
    try (EmbeddedServer server = start(Map.of());
        Socket socket = new Socket("127.0.0.1", server.getPort())) {
      socket.setSoTimeout(30_000);
      for (int request = 0; request < 2; request++) {
        get(socket, "/v1/answers/slow?millis=2500");
        int[] answer = answer(socket.getInputStream());
        assertTrue(answer != null, "request " + request + " was cut off");
        assertEquals(SlowAnswers.ANSWER_BYTES, answer[1]);
      }
    }
  }

  @Test
  void aConnectionSilentBetweenRequestsIsStillClosedAfterTheWait() throws Exception {
    try (EmbeddedServer server = start(Map.of());
        Socket socket = new Socket("127.0.0.1", server.getPort())) {
      socket.setSoTimeout(30_000);
      get(socket, "/v1/answers/slow?millis=0");
      assertEquals(SlowAnswers.ANSWER_BYTES, answer(socket.getInputStream())[1]);

      long silentSince = System.nanoTime();
      int next = socket.getInputStream().read();
      long closedAfter = Duration.ofNanos(System.nanoTime() - silentSince).toMillis();

      assertEquals(-1, next, "the server closed the kept-alive connection");
      assertTrue(closedAfter < 10_000, "closed after " + closedAfter + " ms");
    }
  }

  @Test
  void anAnswerTheClientDoesNotTakeIsStillClosedAfterTheWait() throws Exception {
    int bytes = 64 * 1024 * 1024;
    try (EmbeddedServer server = start(Map.of());
        Socket socket = new Socket()) {
      socket.setReceiveBufferSize(64 * 1024);
      socket.connect(new java.net.InetSocketAddress("127.0.0.1", server.getPort()));
      socket.setSoTimeout(30_000);
      get(socket, "/v1/answers/large?bytes=" + bytes);

      // The client takes nothing for four times the wait, so the server's writes cannot progress.
      Thread.sleep(4_000);
      long received = 0;
      byte[] buffer = new byte[65536];
      try {
        for (int count; (count = socket.getInputStream().read(buffer)) >= 0; ) received += count;
      } catch (java.net.SocketException reset) {
        // The server closed the connection with bytes the client had not read: a reset.
      }

      assertTrue(received < bytes, "received " + received + " of " + bytes + " bytes");
    }
  }

  @Test
  void aBodyTheServerReadsMoreSlowlyThanItArrivesIsReadInFull() throws Exception {
    int bytes = 16 * 1024 * 1024;
    try (EmbeddedServer server = start(Map.of())) {
      HttpResponse<String> response =
          HttpClient.newBuilder()
              .version(HttpClient.Version.HTTP_1_1)
              .build()
              .send(
                  HttpRequest.newBuilder(
                          URI.create(
                              "http://127.0.0.1:"
                                  + server.getPort()
                                  + "/v1/answers/read-slowly?millis=3000"))
                      .header("Content-Type", "application/octet-stream")
                      .timeout(Duration.ofSeconds(30))
                      .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[bytes]))
                      .build(),
                  HttpResponse.BodyHandlers.ofString());

      assertEquals(200, response.statusCode());
      assertEquals(Integer.toString(bytes), response.body());
    }
  }

  @Test
  void overHttp2AnAnswerThatTakesLongerThanTheWaitIsAnsweredInFull() throws Exception {
    try (EmbeddedServer server = start(Map.of("micronaut.server.http-version", "2.0"))) {
      HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).build();
      URI slow =
          URI.create("http://127.0.0.1:" + server.getPort() + "/v1/answers/slow?millis=3000");
      // The first request upgrades the connection to HTTP/2 (h2c); the second is an HTTP/2 stream.
      for (int request = 0; request < 2; request++) {
        HttpResponse<byte[]> response =
            client.send(
                HttpRequest.newBuilder(slow).timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertEquals(HttpClient.Version.HTTP_2, response.version());
        assertEquals(200, response.statusCode());
        assertEquals(SlowAnswers.ANSWER_BYTES, response.body().length);
      }
    }
  }
}
