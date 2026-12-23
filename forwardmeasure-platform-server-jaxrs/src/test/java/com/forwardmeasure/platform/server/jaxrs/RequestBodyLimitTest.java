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
package com.forwardmeasure.platform.server.jaxrs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RequestBodyLimitTest {

  @Test
  void theDefaultIsTheLargestBodyAServiceCanHold() {
    assertEquals(2_147_483_647L, RequestBodyLimit.configured(Map.<String, String>of()::get));
    assertEquals(
        2_147_483_647L, RequestBodyLimit.configured(Map.of(RequestBodyLimit.SETTING, " ")::get));
  }

  @Test
  void theSettingIsReadInBytes() {
    assertEquals(
        5_000_000_000L,
        RequestBodyLimit.configured(Map.of(RequestBodyLimit.SETTING, "5000000000")::get));
  }

  @Test
  void aSettingThatIsNotAPositiveNumberIsRefusedAtStart() {
    for (String wrong : new String[] {"0", "-1", "2GB", "lots"}) {
      IllegalStateException refused =
          assertThrows(
              IllegalStateException.class,
              () -> RequestBodyLimit.configured(Map.of(RequestBodyLimit.SETTING, wrong)::get));
      assertTrue(refused.getMessage().contains(RequestBodyLimit.SETTING), refused.getMessage());
    }
  }

  @Test
  void eachRetiredPerServiceSettingIsRefusedAtStart() {
    for (String retired : RequestBodyLimit.RETIRED_SETTINGS) {
      IllegalStateException refused =
          assertThrows(
              IllegalStateException.class,
              () -> RequestBodyLimit.configured(Map.of(retired, "2M")::get));
      assertTrue(refused.getMessage().contains(retired), refused.getMessage());
      assertTrue(refused.getMessage().contains(RequestBodyLimit.SETTING), refused.getMessage());
    }
  }

  @Test
  void onlyADeclaredLengthPastTheLimitIsRefusedUpFront() {
    assertTrue(RequestBodyLimit.declaresMoreThan("2147483648", Integer.MAX_VALUE));
    assertFalse(RequestBodyLimit.declaresMoreThan("2147483647", Integer.MAX_VALUE));
    assertFalse(RequestBodyLimit.declaresMoreThan(null, 1));
    assertFalse(RequestBodyLimit.declaresMoreThan("not a length", 1));
  }

  @Test
  void theProblemIsTypedAndNamesTheSettingAndTheLimit() {
    Problem problem = RequestBodyLimit.problem(100, "101");
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertEquals(413, problem.getStatus());
    assertTrue(problem.getDetail().contains(RequestBodyLimit.SETTING), problem.getDetail());
    assertTrue(problem.getDetail().contains("100 bytes"), problem.getDetail());
    assertEquals(1, problem.getViolations().size());
    assertEquals("body", problem.getViolations().getFirst().getField());
    assertEquals(
        PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(),
        problem.getViolations().getFirst().getCode());
    assertEquals("101", problem.getViolations().getFirst().getRejectedValue());
  }

  @Test
  void aBodyThatKeptArrivingPastTheLimitIsAnsweredWithTheSameProblem() {
    var mapper = new UnhandledExceptionProblemMapper();
    try (Response response =
        mapper.toResponse(
            new ProcessingException(
                "Error reading entity from input stream.",
                new RequestBodyLimit.BodyTooLargeException(100)))) {
      assertEquals(413, response.getStatus());
      assertEquals("application/problem+json", response.getMediaType().toString());
      Problem problem = (Problem) response.getEntity();
      assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
      assertTrue(problem.getDetail().contains(RequestBodyLimit.SETTING), problem.getDetail());
    }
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
  void aServiceThatStreamsItsBodiesHasNoLimit() {
    assertEquals(
        RequestBodyLimit.UNLIMITED,
        RequestBodyLimit.configured(Map.<String, String>of()::get, true));
  }

  @Test
  void theLimitsSettingStopsAServiceThatStreamsItsBodiesAtStart() {
    var refused =
        assertThrows(
            IllegalStateException.class,
            () -> RequestBodyLimit.configured(Map.of(RequestBodyLimit.SETTING, "100")::get, true));
    assertTrue(refused.getMessage().contains(RequestBodyLimit.SETTING), refused.getMessage());
    assertThrows(
        IllegalStateException.class,
        () -> RequestBodyLimit.configured(Map.of("SELFSAME_MAX_REQUEST_SIZE", "2M")::get, true));
  }

  @Test
  void theDeclarationIsFoundOnTheDeploymentsClasspath() throws Exception {
    try (var declared = declaring(null);
        var plain = new java.net.URLClassLoader(new java.net.URL[0], null)) {
      assertTrue(RequestBodyLimit.streamsBodies(declared));
      assertFalse(RequestBodyLimit.streamsBodies(plain));
      assertEquals(
          RequestBodyLimit.UNLIMITED, (long) on(declared, RequestBodyLimit::fromEnvironment));
      assertEquals(
          RequestBodyLimit.DEFAULT_BYTES, (long) on(plain, RequestBodyLimit::fromEnvironment));
    }
  }
}
