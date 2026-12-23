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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.catalina.connector.Connector;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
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
 * Tomcat waits its connector's {@code connectionTimeout} for each read of a request body; the
 * platform gives it {@link BodyIdleTimeout}'s value through Spring Boot. The server here is Spring
 * Boot's own Tomcat, in the test process, started as a service starts (the platform's environment
 * post-processor found on the classpath), with the setting in its process environment.
 */
class SpringBodyIdleTimeoutTest {
  private static final int CHUNK = 1024;
  private static final int CHUNKS = 3;

  /** An upload route that reads its body from the request stream. */
  static final class UploadServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    /** What the route saw: the byte count it read, or the failure. */
    final transient CompletableFuture<Object> outcome = new CompletableFuture<>();

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
        throws IOException {
      try (InputStream body = request.getInputStream()) {
        long read = body.transferTo(OutputStream.nullOutputStream());
        outcome.complete(read);
        response.setContentType("text/plain");
        response.getWriter().write(Long.toString(read));
      } catch (IOException failed) {
        outcome.complete(failed);
        throw failed;
      }
    }
  }

  @SpringBootConfiguration
  @ImportAutoConfiguration(TomcatServletWebServerAutoConfiguration.class)
  static class UploadApplication {
    @Bean
    UploadServlet uploadServlet() {
      return new UploadServlet();
    }

    @Bean
    ServletRegistrationBean<UploadServlet> uploads(UploadServlet servlet) {
      return new ServletRegistrationBean<>(servlet, "/v1/uploads");
    }
  }

  /** A process environment holding {@code environment} only. */
  private static StandardEnvironment processEnvironment(Map<String, String> environment) {
    Map<String, Object> system = new HashMap<>(environment);
    return new StandardEnvironment() {
      @Override
      public Map<String, Object> getSystemEnvironment() {
        return system;
      }
    };
  }

  /** Starts the service with {@code environment} as its process environment. */
  private static ConfigurableApplicationContext start(Map<String, String> environment) {
    return new SpringApplicationBuilder(UploadApplication.class)
        .web(WebApplicationType.SERVLET)
        .environment(processEnvironment(environment))
        .properties("server.port=0", "server.address=127.0.0.1")
        .run();
  }

  private static Connector connector(ConfigurableApplicationContext context) {
    return ((TomcatWebServer) ((ServletWebServerApplicationContext) context).getWebServer())
        .getTomcat()
        .getConnector();
  }

  /**
   * Sends a body of {@value #CHUNKS} chunks with {@code pause} between them, and returns the
   * response's status code, or -1 when the server cut the connection.
   */
  static int pausedUpload(int port, Duration pause) throws Exception {
    byte[] chunk = new byte[CHUNK];
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(30_000);
      OutputStream out = socket.getOutputStream();
      out.write(
          ("POST /v1/uploads HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                  + "Content-Type: application/octet-stream\r\nContent-Length: "
                  + CHUNK * CHUNKS
                  + "\r\nConnection: close\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.write(chunk);
      out.flush();
      for (int sent = 1; sent < CHUNKS; sent++) {
        Thread.sleep(pause.toMillis());
        out.write(chunk);
        out.flush();
      }
      String statusLine =
          new BufferedReader(
                  new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
              .readLine();
      // "HTTP/1.1 200 OK"; Tomcat sends no reason phrase.
      return statusLine == null ? -1 : Integer.parseInt(statusLine.split(" ")[1]);
    } catch (SocketException cut) {
      return -1;
    }
  }

  private static boolean causedBy(Throwable failure, Class<? extends Throwable> type) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (type.isInstance(cause)) return true;
      if (cause.getCause() == cause) return false;
    }
    return false;
  }

  @Test
  void aBodyThatPausesLongerThanTheWaitIsCutOff() throws Exception {
    try (var context = start(Map.of(BodyIdleTimeout.SETTING, "PT1S"))) {
      int status = pausedUpload(connector(context).getLocalPort(), Duration.ofSeconds(2));

      assertNotEquals(200, status);
      Object outcome = context.getBean(UploadServlet.class).outcome.get(10, TimeUnit.SECONDS);
      assertInstanceOf(IOException.class, outcome);
      assertTrue(causedBy((Throwable) outcome, SocketTimeoutException.class), outcome.toString());
    }
  }

  @Test
  void aBodyThatKeepsArrivingCompletesHoweverLongItTakesInAll() throws Exception {
    try (var context = start(Map.of(BodyIdleTimeout.SETTING, "PT3S"))) {
      // Two pauses of 2 s each: 4 s in all, longer than the 3 s wait, which is per read.
      int status = pausedUpload(connector(context).getLocalPort(), Duration.ofSeconds(2));

      assertEquals(200, status);
      assertEquals(
          (long) CHUNK * CHUNKS,
          context.getBean(UploadServlet.class).outcome.get(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void aSpringServiceWaitsEightMinutesForTheNextChunk() {
    try (var context = start(Map.of())) {
      assertEquals(480_000, connector(context).getProperty("connectionTimeout"));
    }
  }

  @Test
  void tomcatIsGivenTheConfiguredWait() {
    try (var context = start(Map.of(BodyIdleTimeout.SETTING, "PT3S"))) {
      assertEquals(3_000, connector(context).getProperty("connectionTimeout"));
    }
  }

  @Test
  void aNonPositiveOrUnparseableWaitStopsTheServiceAtStart() {
    for (String refused : new String[] {"PT0S", "-PT1M", "eight minutes"}) {
      IllegalStateException failure =
          assertThrows(
              IllegalStateException.class,
              () -> start(Map.of(BodyIdleTimeout.SETTING, refused)).close());
      assertTrue(failure.getMessage().contains(BodyIdleTimeout.SETTING), failure.getMessage());
    }
  }

  @Test
  void theWaitIsTheLastSourceBelowTheServicesOwnConfiguration() {
    StandardEnvironment environment = processEnvironment(Map.of());
    new BodyIdleTimeoutEnvironmentPostProcessor()
        .postProcessEnvironment(environment, new SpringApplication(UploadApplication.class));
    assertEquals(
        "PT8M",
        environment.getProperty(BodyIdleTimeoutEnvironmentPostProcessor.TOMCAT_CONNECTION_TIMEOUT));
    assertNotNull(
        environment.getPropertySources().get(BodyIdleTimeoutEnvironmentPostProcessor.SOURCE));
    assertEquals(
        BodyIdleTimeoutEnvironmentPostProcessor.SOURCE,
        environment.getPropertySources().stream()
            .reduce((first, last) -> last)
            .orElseThrow()
            .getName());
  }
}
