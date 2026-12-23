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
package com.forwardmeasure.platform.quarkus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import io.netty.buffer.ByteBuf;
import io.quarkus.runtime.configuration.DurationConverter;
import io.quarkus.vertx.http.runtime.VertxHttpConfig;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.WithDefault;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.ext.web.Router;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jboss.resteasy.reactive.server.vertx.VertxInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Quarkus waits {@code quarkus.http.read-timeout} for each next chunk of a body a blocking method
 * reads; the platform gives it {@link BodyIdleTimeout}'s value. The server here is Vert.x reading
 * the body through Quarkus REST's own wait, given the value as Quarkus converts it.
 */
class QuarkusBodyIdleTimeoutTest {
  private static final int CHUNK = 1024;
  private static final int CHUNKS = 3;

  private Vertx vertx;

  @BeforeEach
  void startVertx() {
    vertx = Vertx.vertx();
  }

  @AfterEach
  void stopVertx() throws Exception {
    vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
  }

  /** The read timeout Quarkus takes from the platform's source for {@code setting}. */
  private static Duration readTimeoutFor(String setting) {
    String value =
        new BodyIdleTimeoutConfigSource(Map.of(BodyIdleTimeout.SETTING, setting)::get)
            .getValue(BodyIdleTimeoutConfigSource.QUARKUS_READ_TIMEOUT);
    return new DurationConverter().convert(value);
  }

  /**
   * Quarkus REST's own wait for the next chunk of a body ({@code VertxInputStream} reads through
   * it): each {@code readBlocking} waits at most the timeout for a chunk, then closes the
   * connection and fails with "Read timed out".
   */
  static final class BodyChunks extends VertxInputStream.VertxBlockingInput {
    BodyChunks(HttpServerRequest request, long timeoutMillis) {
      super(request, timeoutMillis);
    }

    long readAll() throws IOException {
      long read = 0;
      for (ByteBuf chunk = readBlocking(); chunk != null; chunk = readBlocking()) {
        read += chunk.readableBytes();
      }
      return read;
    }
  }

  /**
   * A server whose one route reads the body as Quarkus REST does for a blocking method, waiting
   * {@code readTimeout} for each chunk; {@code outcome} is the byte count read, or the failure.
   */
  private int serve(Duration readTimeout, CompletableFuture<Object> outcome) throws Exception {
    Router router = Router.router(vertx);
    router
        .post("/v1/uploads")
        .handler(
            context -> {
              context.request().pause();
              vertx.executeBlocking(
                  () -> {
                    try {
                      long read =
                          new BodyChunks(context.request(), readTimeout.toMillis()).readAll();
                      outcome.complete(read);
                      context.response().end(Long.toString(read));
                    } catch (IOException failed) {
                      outcome.complete(failed);
                      if (!context.response().closed()) context.response().setStatusCode(500).end();
                    }
                    return null;
                  });
            });
    HttpServer server =
        vertx
            .createHttpServer()
            .requestHandler(router)
            .listen(0, "127.0.0.1")
            .toCompletionStage()
            .toCompletableFuture()
            .get(10, TimeUnit.SECONDS);
    return server.actualPort();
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

  @Test
  void aBodyThatPausesLongerThanTheWaitIsCutOff() throws Exception {
    CompletableFuture<Object> outcome = new CompletableFuture<>();
    int port = serve(readTimeoutFor("PT1S"), outcome);

    int status = pausedUpload(port, Duration.ofSeconds(2));

    assertNotEquals(200, status);
    assertInstanceOf(IOException.class, outcome.get(10, TimeUnit.SECONDS));
  }

  @Test
  void aBodyThatKeepsArrivingCompletesHoweverLongItTakesInAll() throws Exception {
    CompletableFuture<Object> outcome = new CompletableFuture<>();
    int port = serve(readTimeoutFor("PT3S"), outcome);

    // Two pauses of 2 s each: 4 s in all, longer than the 3 s wait, which is per chunk.
    int status = pausedUpload(port, Duration.ofSeconds(2));

    assertEquals(200, status);
    assertEquals((long) CHUNK * CHUNKS, outcome.get(10, TimeUnit.SECONDS));
  }

  @Test
  void quarkusIsGivenEightMinutesInsteadOfItsOwnSixtySeconds() {
    var source = new BodyIdleTimeoutConfigSource(Map.<String, String>of()::get);
    assertEquals("PT8M", source.getValue(BodyIdleTimeoutConfigSource.QUARKUS_READ_TIMEOUT));
    assertEquals(
        Duration.ofMinutes(8),
        new DurationConverter()
            .convert(source.getValue(BodyIdleTimeoutConfigSource.QUARKUS_READ_TIMEOUT)));
    assertEquals(Duration.ofSeconds(3), readTimeoutFor("PT3S"));
    assertTrue(source.getOrdinal() < 250, "below a service's own application configuration");
  }

  /**
   * What a Quarkus service reads for {@code name}, the {@link VertxHttpConfig} member {@code
   * member}: the value of every source discovered on the classpath (as Quarkus discovers them),
   * else Quarkus's own default for the member.
   */
  private static Duration effective(String name, String member) throws Exception {
    SmallRyeConfig config = new SmallRyeConfigBuilder().addDiscoveredSources().build();
    String quarkusDefault =
        VertxHttpConfig.class.getMethod(member).getAnnotation(WithDefault.class).value();
    return new DurationConverter()
        .convert(config.getOptionalValue(name, String.class).orElse(quarkusDefault));
  }

  @Test
  void aQuarkusServiceWaitsEightMinutesForTheNextChunk() throws Exception {
    assertEquals(Duration.ofMinutes(8), effective("quarkus.http.read-timeout", "readTimeout"));
    assertEquals(
        Duration.ofMinutes(30),
        effective("quarkus.http.idle-timeout", "idleTimeout"),
        "Quarkus's own, unchanged");
  }

  @Test
  void theConnectionsIdleTimeoutIsNeverShorterThanTheWait() throws Exception {
    WithDefault quarkusDefault =
        VertxHttpConfig.class.getMethod("idleTimeout").getAnnotation(WithDefault.class);
    assertEquals(
        BodyIdleTimeoutConfigSource.QUARKUS_IDLE_DEFAULT,
        new DurationConverter().convert(quarkusDefault.value()));
    assertEquals(
        "PT30M",
        new BodyIdleTimeoutConfigSource(Map.<String, String>of()::get)
            .getValue(BodyIdleTimeoutConfigSource.QUARKUS_IDLE_TIMEOUT));
    assertEquals(
        "PT45M",
        new BodyIdleTimeoutConfigSource(Map.of(BodyIdleTimeout.SETTING, "PT45M")::get)
            .getValue(BodyIdleTimeoutConfigSource.QUARKUS_IDLE_TIMEOUT));
  }

  @Test
  void aNonPositiveOrUnparseableWaitStopsTheServiceAtStart() {
    for (String refused : new String[] {"PT0S", "-PT1M", "eight minutes"}) {
      var source = new BodyIdleTimeoutConfigSource(Map.of(BodyIdleTimeout.SETTING, refused)::get);
      IllegalStateException failure =
          assertThrows(
              IllegalStateException.class,
              () -> source.getValue(BodyIdleTimeoutConfigSource.QUARKUS_READ_TIMEOUT));
      assertTrue(failure.getMessage().contains(BodyIdleTimeout.SETTING), failure.getMessage());
    }
  }
}
