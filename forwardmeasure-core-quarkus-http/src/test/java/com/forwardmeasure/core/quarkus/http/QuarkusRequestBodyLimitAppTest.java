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
package com.forwardmeasure.core.quarkus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.core.api.JsonTrees;
import com.forwardmeasure.core.server.jaxrs.RequestBodyLimit;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.openworkflow.common.model.Violation;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * A Quarkus application in the test process (Quarkus REST with Jackson, this module and the
 * platform's JAX-RS problem mappers, as a service has them; no dev services), with a 300-byte body
 * limit and a 1 s idle timeout ({@code application.properties}).
 *
 * <p>Every body larger than the limit gets the platform's typed 413 problem, whether the request
 * declares its length or sends the body without one (chunked); a body within the limit is bound.
 * And the idle close never ends an answer the server is still working on.
 */
@QuarkusTest
class QuarkusRequestBodyLimitAppTest {
  private static final long LIMIT = 300;

  private final ObjectMapper mapper = JsonTrees.mapper();
  private final HttpClient client =
      HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  @TestHTTPResource("/v1/bodies")
  URI bodies;

  /** A JSON body of a generated model, of about {@code bytes} bytes. */
  private byte[] body(int bytes) throws Exception {
    return mapper.writeValueAsBytes(
        new Problem()
            .type(PlatformProblemType.BAD_REQUEST.getValue())
            .title("Bad")
            .status(400)
            .detail("d".repeat(bytes)));
  }

  private HttpResponse<String> post(String path, byte[] body, boolean declared) throws Exception {
    HttpRequest.BodyPublisher publisher =
        declared
            ? HttpRequest.BodyPublishers.ofByteArray(body)
            // No length known up front: the client sends the body chunked.
            : HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    return client.send(
        HttpRequest.newBuilder(URI.create(bodies + path))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(publisher)
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private void assertTheTypedProblem(HttpResponse<String> response, String declared)
      throws Exception {
    assertEquals(413, response.statusCode(), response.body());
    assertTrue(
        response
            .headers()
            .firstValue("Content-Type")
            .orElseThrow()
            .startsWith("application/problem+json"),
        response.headers().toString());
    Problem problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertEquals(413, problem.getStatus());
    assertEquals(1, problem.getViolations().size());
    Violation violation = problem.getViolations().getFirst();
    assertEquals("body", violation.getField());
    assertEquals(PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(), violation.getCode());
    assertTrue(violation.getMessage().contains(RequestBodyLimit.SETTING), violation.getMessage());
    assertTrue(violation.getMessage().contains(Long.toString(LIMIT)), violation.getMessage());
    assertEquals(declared, violation.getRejectedValue());
  }

  @Test
  void aBodyWithinTheLimitIsBoundWhetherItsLengthIsDeclaredOrNot() throws Exception {
    byte[] small = body(10);
    assertTrue(small.length <= LIMIT, small.length + " bytes");
    for (boolean declared : new boolean[] {true, false}) {
      HttpResponse<String> response = post("", small, declared);
      assertEquals(200, response.statusCode(), response.body());
      assertEquals("d".repeat(10), response.body());
    }
  }

  @Test
  void aLargerDeclaredBodyGetsTheTypedProblem() throws Exception {
    byte[] large = body(500);
    assertTheTypedProblem(post("", large, true), Integer.toString(large.length));
  }

  @Test
  void aLargerChunkedBodyGetsTheTypedProblem() throws Exception {
    assertTheTypedProblem(post("", body(500), false), null);
  }

  @Test
  void aLargerChunkedBodyPastQuarkusRestsInputBufferGetsTheTypedProblem() throws Exception {
    // Past Quarkus REST's 10 KiB input buffer: the rest is read through its body stream.
    assertTheTypedProblem(post("", body(64 * 1024), false), null);
  }

  @Test
  void aLargerChunkedBodyReadOnTheEventLoopGetsTheTypedProblem() throws Exception {
    assertTheTypedProblem(post("/non-blocking", body(500), false), null);
    assertTheTypedProblem(post("/non-blocking", body(64 * 1024), false), null);
  }

  @Test
  void anAnswerThatTakesLongerThanTheIdleTimeoutIsAnsweredInFull() throws Exception {
    HttpResponse<String> response =
        client.send(
            HttpRequest.newBuilder(URI.create(bodies + "/slow?millis=3000&bytes=100000"))
                .timeout(Duration.ofSeconds(30))
                .build(),
            HttpResponse.BodyHandlers.ofString());

    assertEquals(200, response.statusCode());
    assertEquals(100_000, response.body().length());
  }
}
