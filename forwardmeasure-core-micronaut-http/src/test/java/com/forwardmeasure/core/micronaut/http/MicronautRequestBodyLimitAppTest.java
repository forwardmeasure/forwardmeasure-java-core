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
package com.forwardmeasure.core.micronaut.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.core.api.JsonTrees;
import com.forwardmeasure.core.server.jaxrs.RequestBodyLimit;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.openworkflow.common.model.Violation;
import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The platform's request-body limit in Micronaut's own Netty server, for a route that binds its
 * whole body: a body past the limit gets the typed problem whether its length is declared or not
 * (Micronaut refuses an arriving body past its maximum request size with {@code
 * ContentLengthExceededException}, which {@link MicronautContentLengthExceededProblemHandler}
 * answers).
 */
class MicronautRequestBodyLimitAppTest {
  private static final ObjectMapper MAPPER = JsonTrees.mapper();

  private static EmbeddedServer server;

  private static URI bound;

  private final HttpClient client =
      HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  @BeforeAll
  static void start() {
    server =
        ApplicationContext.run(
            EmbeddedServer.class,
            Map.of(
                "micronaut.server.port",
                -1,
                "micronaut.server.host",
                "127.0.0.1",
                BoundBodies.ENABLED,
                true));
    bound = URI.create("http://127.0.0.1:" + server.getPort() + "/v1/bound");
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  /** A JSON body of a generated model, of about {@code bytes} bytes. */
  private static byte[] body(int bytes) throws Exception {
    return MAPPER.writeValueAsBytes(
        new Problem()
            .type(PlatformProblemType.BAD_REQUEST.getValue())
            .title("Bad")
            .status(400)
            .detail("d".repeat(bytes)));
  }

  private HttpResponse<String> post(byte[] body, boolean declared) throws Exception {
    HttpRequest.BodyPublisher publisher =
        declared
            ? HttpRequest.BodyPublishers.ofByteArray(body)
            // No length known up front: the client sends the body chunked.
            : HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    return client.send(
        HttpRequest.newBuilder(bound)
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(publisher)
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static void assertTheTypedProblem(HttpResponse<String> response, String declared)
      throws Exception {
    assertEquals(413, response.statusCode(), response.body());
    assertTrue(
        response
            .headers()
            .firstValue("Content-Type")
            .orElseThrow()
            .startsWith("application/problem+json"),
        response.headers().toString());
    Problem problem = MAPPER.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertEquals(413, problem.getStatus());
    assertEquals(1, problem.getViolations().size());
    Violation violation = problem.getViolations().getFirst();
    assertEquals("body", violation.getField());
    assertEquals(PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(), violation.getCode());
    assertTrue(violation.getMessage().contains(RequestBodyLimit.SETTING), violation.getMessage());
    assertTrue(
        violation.getMessage().contains(Long.toString(BoundBodies.LIMIT)), violation.getMessage());
    assertEquals(declared, violation.getRejectedValue());
  }

  @Test
  void aBodyWithinTheLimitIsBoundWhetherItsLengthIsDeclaredOrNot() throws Exception {
    byte[] small = body(10);
    assertTrue(small.length <= BoundBodies.LIMIT, small.length + " bytes");
    for (boolean declared : new boolean[] {true, false}) {
      HttpResponse<String> response = post(small, declared);
      assertEquals(200, response.statusCode(), response.body());
      assertEquals(Integer.toString(small.length), response.body());
    }
  }

  @Test
  void aLargerDeclaredBodyGetsTheTypedProblem() throws Exception {
    byte[] large = body(500);
    assertTheTypedProblem(post(large, true), Integer.toString(large.length));
  }

  @Test
  void aLargerChunkedBodyGetsTheTypedProblem() throws Exception {
    assertTheTypedProblem(post(body(500), false), null);
  }

  @Test
  void aMuchLargerChunkedBodyGetsTheTypedProblem() throws Exception {
    assertTheTypedProblem(post(body(64 * 1024), false), null);
  }
}
