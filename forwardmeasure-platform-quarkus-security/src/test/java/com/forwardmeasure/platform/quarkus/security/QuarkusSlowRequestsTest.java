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
package com.forwardmeasure.platform.quarkus.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.server.jaxrs.SlowRequests;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.ext.web.Router;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Quarkus's route filter watches each request from its arrival until its answer ends, over a real
 * Vert.x router and real HTTP, without starting Quarkus.
 */
class QuarkusSlowRequestsTest {
  private final SlowRequests watchdog = SlowRequests.shared();
  private final AtomicInteger watchedWhileRunning = new AtomicInteger(-1);
  private Vertx vertx;
  private HttpServer server;

  @BeforeEach
  void startRouter() throws Exception {
    vertx = Vertx.vertx();
    Router router = Router.router(vertx);
    router.route().handler(QuarkusSlowRequests.watch(watchdog));
    router
        .get("/v1/workflows")
        .handler(
            context -> {
              watchedWhileRunning.set(watchdog.open());
              assertTrue(context.get(QuarkusSlowRequests.WATCH) instanceof SlowRequests.Request);
              context.response().setStatusCode(200).end("[]");
            });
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

  @Test
  void itRunsBeforeAuthentication() {
    // Quarkus runs a route filter of higher priority first; it authenticates at 200.
    assertTrue(QuarkusSlowRequests.PRIORITY > 300);
  }

  @Test
  void aRequestIsWatchedWhileItRunsAndNoLongerOnceAnswered() throws Exception {
    int before = watchdog.open();

    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + server.actualPort() + "/v1/workflows"))
                    .timeout(Duration.ofSeconds(10))
                    .build(),
                HttpResponse.BodyHandlers.ofString());

    assertEquals(200, response.statusCode());
    assertEquals(before + 1, watchedWhileRunning.get());
    // The end handler runs once the answer is written, which can be just after the client has it.
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    while (watchdog.open() != before && System.nanoTime() < deadline) {
      Thread.onSpinWait();
    }
    assertEquals(before, watchdog.open());
  }
}
