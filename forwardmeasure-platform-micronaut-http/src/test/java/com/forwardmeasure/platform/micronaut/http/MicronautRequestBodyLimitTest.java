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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.exceptions.ContentLengthExceededException;
import io.micronaut.http.server.HttpServerConfiguration;
import org.junit.jupiter.api.Test;

class MicronautRequestBodyLimitTest {

  @Test
  void micronautIsGivenThePlatformLimitInsteadOfItsOwnTenAndOneMegabytes() {
    HttpServerConfiguration configuration = new HttpServerConfiguration();
    HttpServerConfiguration.MultipartConfiguration multipart =
        new HttpServerConfiguration.MultipartConfiguration();
    configuration.setMultipart(multipart);

    new MicronautRequestBodyLimit(() -> RequestBodyLimit.DEFAULT_BYTES).apply(configuration);

    assertEquals(2_147_483_647L, configuration.getMaxRequestSize());
    assertEquals(2_147_483_647L, configuration.getMaxRequestBufferSize());
    assertEquals(2_147_483_647L, multipart.getMaxFileSize());
  }

  @Test
  void theDefaultConstructorReadsTheOneSetting() {
    HttpServerConfiguration configuration = new HttpServerConfiguration();
    new MicronautRequestBodyLimit().apply(configuration);
    assertEquals(RequestBodyLimit.fromEnvironment(), configuration.getMaxRequestSize());
  }

  @Test
  void aBodyPastTheLimitIsAnsweredWithThePlatformsTypedProblem() throws Exception {
    var request = HttpRequest.POST("/v1/uploads", "x").header("Content-Length", "101");

    var response =
        new MicronautContentLengthExceededProblemHandler(100)
            .handle(request, new ContentLengthExceededException(100, 101));

    assertEquals(413, response.code());
    assertEquals("application/problem+json", response.getContentType().orElseThrow().toString());
    var problem = MicronautContentLengthExceededProblemHandler.read(response.body());
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertTrue(problem.getDetail().contains(RequestBodyLimit.SETTING), problem.getDetail());
    assertTrue(problem.getDetail().contains("100 bytes"), problem.getDetail());
    assertEquals(
        PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(),
        problem.getViolations().getFirst().getCode());
    assertEquals("101", problem.getViolations().getFirst().getRejectedValue());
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
  void aServiceThatStreamsItsBodiesIsGivenNoBodyLimit() throws Exception {
    try (var declared = declaring(getClass().getClassLoader())) {
      HttpServerConfiguration configuration = new HttpServerConfiguration();
      HttpServerConfiguration.MultipartConfiguration multipart =
          new HttpServerConfiguration.MultipartConfiguration();
      configuration.setMultipart(multipart);

      on(declared, () -> new MicronautRequestBodyLimit().apply(configuration));

      assertEquals(Long.MAX_VALUE, configuration.getMaxRequestSize());
      assertEquals(
          Integer.MAX_VALUE, configuration.getMaxRequestBufferSize(), "an int in Micronaut");
      assertEquals(Long.MAX_VALUE, multipart.getMaxFileSize());
    }
  }

  @Test
  void theLimitsSettingStopsAServiceThatStreamsItsBodiesAtStart() {
    assertThrows(
        IllegalStateException.class,
        () ->
            new MicronautRequestBodyLimit(
                    () ->
                        RequestBodyLimit.configured(
                            java.util.Map.of(RequestBodyLimit.SETTING, "100")::get, true))
                .apply(new HttpServerConfiguration()));
  }
}
