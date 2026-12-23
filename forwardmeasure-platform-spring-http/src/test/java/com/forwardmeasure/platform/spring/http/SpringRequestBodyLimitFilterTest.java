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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.JsonTrees;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SpringRequestBodyLimitFilterTest {
  private final ObjectMapper mapper = JsonTrees.mapper();
  private final SpringRequestBodyLimitFilter filter = new SpringRequestBodyLimitFilter(100, mapper);

  private static MockHttpServletRequest post(int bytes, boolean declared) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/uploads");
    request.setContent(new byte[bytes]);
    if (!declared) request.removeHeader("Content-Length");
    else request.addHeader("Content-Length", Integer.toString(bytes));
    return request;
  }

  @Test
  void theDefaultIsThePlatformsOneLimit() {
    assertEquals(RequestBodyLimit.fromEnvironment(), new SpringRequestBodyLimitFilter().limit());
  }

  @Test
  void aBodyOfTheLimitReachesTheService() throws Exception {
    AtomicBoolean reached = new AtomicBoolean();
    filter.doFilter(
        post(100, true),
        new MockHttpServletResponse(),
        (request, answer) -> {
          assertArrayEquals(new byte[100], request.getInputStream().readAllBytes());
          reached.set(true);
        });
    assertTrue(reached.get());
  }

  @Test
  void aLargerDeclaredBodyIsRefusedWithTheTypedProblemBeforeTheService() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicBoolean reached = new AtomicBoolean();

    filter.doFilter(post(101, true), response, (request, answer) -> reached.set(true));

    assertFalse(reached.get());
    assertEquals(413, response.getStatus());
    assertEquals("application/problem+json", response.getContentType());
    Problem problem = mapper.readValue(response.getContentAsByteArray(), Problem.class);
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertTrue(problem.getDetail().contains(RequestBodyLimit.SETTING), problem.getDetail());
    assertEquals(
        PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(),
        problem.getViolations().getFirst().getCode());
  }

  @Test
  void aBodyWithoutALengthIsRefusedByTypeOnceItPassesTheLimit() throws Exception {
    filter.doFilter(
        post(101, false),
        new MockHttpServletResponse(),
        (request, answer) -> {
          var stream = ((HttpServletRequest) request).getInputStream();
          RequestBodyLimit.BodyTooLargeException refused =
              assertThrows(RequestBodyLimit.BodyTooLargeException.class, stream::readAllBytes);
          assertEquals(100, refused.limit());
        });
  }

  @Test
  void aBodyWithoutALengthWithinTheLimitIsReadWhole() throws Exception {
    filter.doFilter(
        post(100, false),
        new MockHttpServletResponse(),
        (request, answer) -> assertEquals(100, request.getInputStream().readAllBytes().length));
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
  void aServiceThatStreamsItsBodiesHandsEveryBodyOnAsItCame() throws Exception {
    try (var declared = declaring(getClass().getClassLoader())) {
      SpringRequestBodyLimitFilter streaming = on(declared, SpringRequestBodyLimitFilter::new);
      assertEquals(RequestBodyLimit.UNLIMITED, streaming.limit());

      MockHttpServletRequest huge = new MockHttpServletRequest("POST", "/v1/graph/subgraph");
      huge.addHeader("Content-Length", "5000000000");
      AtomicBoolean reached = new AtomicBoolean();
      streaming.doFilter(
          huge,
          new MockHttpServletResponse(),
          (request, answer) -> {
            assertTrue(request == huge, "the request itself, not a counting wrapper");
            reached.set(true);
          });
      assertTrue(reached.get());
    }
  }

  @Test
  void theLimitsSettingStopsAServiceThatStreamsItsBodiesAtStart() {
    assertThrows(
        IllegalStateException.class,
        () ->
            RequestBodyLimit.configured(
                java.util.Map.of(RequestBodyLimit.SETTING, "1")::get, true));
  }
}
