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
package com.forwardmeasure.platform.spring.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.apache.catalina.connector.Connector;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.StandardEnvironment;

/**
 * Tomcat's {@code connectionTimeout}, which the platform sets to {@link BodyIdleTimeout}'s wait, is
 * a socket read (and write) timeout: Tomcat waits for the client no longer than that, but a servlet
 * that works on its answer has no read or write pending, so no wait runs then. The server here is
 * Spring Boot's own Tomcat, in the test process, with a 1 s wait.
 */
class SpringPendingAnswerTest {
  private static final int ANSWER_BYTES = 100_000;

  /**
   * Answers {@value #ANSWER_BYTES} bytes after {@code millis} of work; with {@code split}, writes
   * half of it first, works, then writes the rest.
   */
  static final class SlowServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
        throws IOException {
      long millis = Long.parseLong(request.getParameter("millis"));
      boolean split = request.getParameter("split") != null;
      byte[] answer = new byte[ANSWER_BYTES];
      Arrays.fill(answer, (byte) 'a');
      response.setContentType("application/octet-stream");
      response.setContentLength(ANSWER_BYTES);
      OutputStream out = response.getOutputStream();
      try {
        if (split) {
          out.write(answer, 0, ANSWER_BYTES / 2);
          out.flush();
        }
        Thread.sleep(millis);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new IOException("interrupted", interrupted);
      }
      if (split) out.write(answer, ANSWER_BYTES / 2, ANSWER_BYTES - ANSWER_BYTES / 2);
      else out.write(answer);
    }
  }

  @SpringBootConfiguration
  @ImportAutoConfiguration(TomcatServletWebServerAutoConfiguration.class)
  static class SlowApplication {
    @Bean
    ServletRegistrationBean<SlowServlet> answers() {
      return new ServletRegistrationBean<>(new SlowServlet(), "/v1/answers/slow");
    }
  }

  private static ConfigurableApplicationContext start() {
    Map<String, Object> system = new HashMap<>(Map.of(BodyIdleTimeout.SETTING, "PT1S"));
    return new SpringApplicationBuilder(SlowApplication.class)
        .web(WebApplicationType.SERVLET)
        .environment(
            new StandardEnvironment() {
              @Override
              public Map<String, Object> getSystemEnvironment() {
                return system;
              }
            })
        .properties("server.port=0", "server.address=127.0.0.1")
        .run();
  }

  private static Connector connector(ConfigurableApplicationContext context) {
    return ((TomcatWebServer) ((ServletWebServerApplicationContext) context).getWebServer())
        .getTomcat()
        .getConnector();
  }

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
      if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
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
  void theConnectorWaitsTheConfiguredSecond() {
    try (var context = start()) {
      assertEquals(1_000, connector(context).getProperty("connectionTimeout"));
    }
  }

  @Test
  void anAnswerThatTakesLongerThanTheWaitIsAnsweredInFull() throws Exception {
    try (var context = start();
        Socket socket = new Socket("127.0.0.1", connector(context).getLocalPort())) {
      socket.setSoTimeout(30_000);
      get(socket, "/v1/answers/slow?millis=3000");

      int[] answer = answer(socket.getInputStream());

      assertTrue(answer != null, "the server closed the connection before answering");
      assertEquals(200, answer[0]);
      assertEquals(ANSWER_BYTES, answer[1]);
    }
  }

  @Test
  void anAnswerThatPausesLongerThanTheWaitWhileWrittenIsAnsweredInFull() throws Exception {
    try (var context = start();
        Socket socket = new Socket("127.0.0.1", connector(context).getLocalPort())) {
      socket.setSoTimeout(30_000);
      get(socket, "/v1/answers/slow?millis=3000&split=true");

      int[] answer = answer(socket.getInputStream());

      assertTrue(answer != null, "the server closed the connection before answering");
      assertEquals(ANSWER_BYTES, answer[1]);
    }
  }

  @Test
  void theConnectionStaysUsableForTheNextRequestAfterALongAnswer() throws Exception {
    try (var context = start();
        Socket socket = new Socket("127.0.0.1", connector(context).getLocalPort())) {
      socket.setSoTimeout(30_000);
      for (int request = 0; request < 2; request++) {
        get(socket, "/v1/answers/slow?millis=2500");
        int[] answer = answer(socket.getInputStream());
        assertTrue(answer != null, "request " + request + " was cut off");
        assertEquals(ANSWER_BYTES, answer[1]);
      }
    }
  }

  @Test
  void aConnectionSilentBetweenRequestsIsStillClosedAfterTheWait() throws Exception {
    try (var context = start();
        Socket socket = new Socket("127.0.0.1", connector(context).getLocalPort())) {
      socket.setSoTimeout(30_000);
      get(socket, "/v1/answers/slow?millis=0");
      assertEquals(ANSWER_BYTES, answer(socket.getInputStream())[1]);

      long silentSince = System.nanoTime();
      int next = socket.getInputStream().read();
      long closedAfter = Duration.ofNanos(System.nanoTime() - silentSince).toMillis();

      assertEquals(-1, next, "the server closed the kept-alive connection");
      assertTrue(closedAfter < 10_000, "closed after " + closedAfter + " ms");
    }
  }
}
