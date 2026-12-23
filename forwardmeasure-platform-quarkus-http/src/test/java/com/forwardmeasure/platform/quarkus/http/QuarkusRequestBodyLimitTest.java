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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.JsonTrees;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.ext.web.Router;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuarkusRequestBodyLimitTest {
  private static final long LIMIT = 100;
  private final ObjectMapper mapper = JsonTrees.mapper();
  private Vertx vertx;
  private HttpServer server;

  @BeforeEach
  void startRouter() throws Exception {
    vertx = Vertx.vertx();
    Router router = Router.router(vertx);
    router.route().handler(QuarkusRequestBodyLimit.refuse(LIMIT, mapper));
    router
        .post("/v1/uploads")
        .handler(
            context ->
                context.request().body().onSuccess(body -> context.response().end("accepted")));
    server =
        vertx
            .createHttpServer()
            .requestHandler(router)
            .listen(0, "127.0.0.1")
            .toCompletionStage()
            .toCompletableFuture()
            .get(10, TimeUnit.SECONDS);
  }

  @AfterEach
  void stopRouter() throws Exception {
    vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
  }

  private HttpResponse<String> post(int bytes) throws Exception {
    return HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .build()
        .send(
            HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + server.actualPort() + "/v1/uploads"))
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[bytes]))
                .build(),
            HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void itRunsBeforeEveryOtherFilter() {
    assertTrue(QuarkusRequestBodyLimit.PRIORITY > 10_000);
  }

  @Test
  void aBodyOfTheLimitIsAccepted() throws Exception {
    HttpResponse<String> response = post((int) LIMIT);
    assertEquals(200, response.statusCode());
    assertEquals("accepted", response.body());
  }

  @Test
  void aLargerDeclaredBodyIsRefusedWithTheTypedProblem() throws Exception {
    HttpResponse<String> response = post((int) LIMIT + 1);

    assertEquals(413, response.statusCode());
    assertEquals(
        "application/problem+json", response.headers().firstValue("Content-Type").orElseThrow());
    Problem problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertTrue(problem.getDetail().contains(RequestBodyLimit.SETTING), problem.getDetail());
    assertEquals(
        PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(),
        problem.getViolations().getFirst().getCode());
    assertEquals("101", problem.getViolations().getFirst().getRejectedValue());
  }

  @Test
  void quarkusIsGivenThePlatformLimitInsteadOfItsOwnTenMegabytes() {
    var source = new RequestBodyLimitConfigSource(Map.<String, String>of()::get);
    assertEquals("2147483647", source.getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT));
    assertEquals(
        "2147483647", source.getValue(RequestBodyLimitConfigSource.QUARKUS_FORM_ATTRIBUTE_LIMIT));
    assertEquals(
        "5000000000",
        new RequestBodyLimitConfigSource(Map.of(RequestBodyLimit.SETTING, "5000000000")::get)
            .getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT));
    assertTrue(source.getOrdinal() < 250, "below a service's own application configuration");
  }

  @Test
  void aRetiredPerServiceSettingStopsTheServiceAtStart() {
    var source = new RequestBodyLimitConfigSource(Map.of("NEXOGRAPH_MAX_REQUEST_SIZE", "2M")::get);
    assertThrows(
        IllegalStateException.class, () -> source.getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT));
  }

  /** A classpath on which a deployment declares it streams its request bodies. */
  static java.net.URLClassLoader declaring(ClassLoader parent) throws java.io.IOException {
    java.nio.file.Path root = java.nio.file.Files.createTempDirectory("streams-declared");
    java.nio.file.Path declaration = root.resolve(RequestBodyLimit.STREAMS_DECLARATION);
    java.nio.file.Files.createDirectories(declaration.getParent());
    java.nio.file.Files.writeString(
        declaration, "Reads its growing bodies from the request stream.");
    return new java.net.URLClassLoader(new java.net.URL[] {root.toUri().toURL()}, parent);
  }

  /** Runs {@code work} with {@code loader} as the thread's classpath. */
  static <T> T on(ClassLoader loader, java.util.function.Supplier<T> work) {
    Thread thread = Thread.currentThread();
    ClassLoader before = thread.getContextClassLoader();
    thread.setContextClassLoader(loader);
    try {
      return work.get();
    } finally {
      thread.setContextClassLoader(before);
    }
  }

  @Test
  void aServiceThatStreamsItsBodiesIsGivenNoBodyLimit() {
    var source = new RequestBodyLimitConfigSource(Map.<String, String>of()::get, true);
    assertEquals("9223372036854775807", source.getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT));
    assertEquals(
        "2147483647",
        source.getValue(RequestBodyLimitConfigSource.QUARKUS_FORM_ATTRIBUTE_LIMIT),
        "Vert.x's form field limit is an int");
    assertEquals(
        "2147483647",
        new RequestBodyLimitConfigSource(Map.of(RequestBodyLimit.SETTING, "5000000000")::get)
            .getValue(RequestBodyLimitConfigSource.QUARKUS_FORM_ATTRIBUTE_LIMIT));
  }

  @Test
  void theLimitsSettingStopsAServiceThatStreamsItsBodiesAtStart() {
    var source =
        new RequestBodyLimitConfigSource(Map.of(RequestBodyLimit.SETTING, "100")::get, true);
    assertThrows(
        IllegalStateException.class, () -> source.getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT));
  }

  @Test
  void theDefaultSourceReadsTheDeploymentsDeclaration() throws Exception {
    try (var declared = declaring(getClass().getClassLoader())) {
      var source = on(declared, RequestBodyLimitConfigSource::new);
      assertEquals(
          Long.toString(RequestBodyLimit.UNLIMITED),
          source.getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT));
    }
  }
}
