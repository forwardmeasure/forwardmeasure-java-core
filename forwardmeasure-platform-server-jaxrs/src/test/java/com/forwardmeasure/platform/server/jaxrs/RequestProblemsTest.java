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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestProblemsTest {
  @Test
  void normalizesKnownUnknownAndMissingHttpReasonPhrases() {
    assertEquals("Not Found", RequestProblems.httpError(404).getTitle());
    assertEquals(
        PlatformProblemType.NOT_FOUND.getValue(), RequestProblems.httpError(404).getType());
    assertEquals(
        PlatformProblemType.UNCLASSIFIED_CLIENT_ERROR.getValue(),
        RequestProblems.httpError(499).getType(),
        "a status with no type of its own is unclassified, never about:blank");
    assertEquals(
        PlatformProblemType.UNCLASSIFIED_SERVER_ERROR.getValue(),
        RequestProblems.httpError(507).getType());
    assertEquals("HTTP 499", RequestProblems.httpError(499).getTitle());
    assertEquals("HTTP 499", RequestProblems.httpError(499).getDetail());
    assertEquals("HTTP 400", RequestProblems.httpError(400, null, null).getDetail());
    assertEquals("HTTP 400", RequestProblems.httpError(400, " ", null).getTitle());
    assertEquals(
        "client detail",
        RequestProblems.httpError(400, "Bad Request", "client detail").getDetail());
  }

  @Test
  void boundsScalarEchoesAndNeverSerializesAnObjectOrRequestBody() {
    for (Object scalar :
        List.of(
            "text",
            42,
            true,
            java.time.DayOfWeek.MONDAY,
            UUID.fromString("01234567-89ab-cdef-0123-456789abcdef"),
            Instant.parse("2026-10-07T00:00:00Z"))) {
      assertEquals(scalar.toString(), RequestProblems.rejectedValue(scalar));
    }
    assertEquals("x".repeat(256), RequestProblems.rejectedValue("x".repeat(257)));
    assertEquals("x".repeat(256), RequestProblems.rejectedValue("x".repeat(256)));
    assertNull(RequestProblems.rejectedValue(null));
    assertNull(
        RequestProblems.rejectedValue(
            new Object() {
              public String toString() {
                throw new AssertionError("request object must not be echoed");
              }
            }));
  }

  @Test
  void sortsViolationsByFieldThenCodeWithoutMutatingTheInput() {
    var violations =
        List.of(
            RequestProblems.violation("z", PlatformViolationCode.INVALID_VALUE, null),
            RequestProblems.violation("a", PlatformViolationCode.WRONG_TYPE, null),
            RequestProblems.violation("a", PlatformViolationCode.INVALID_VALUE, null));
    var problem = RequestProblems.badRequest(violations);
    assertEquals(
        List.of("a:invalid_value", "a:wrong_type", "z:invalid_value"),
        problem.getViolations().stream().map(v -> v.getField() + ":" + v.getCode()).toList());
    assertEquals(PlatformProblemType.BAD_REQUEST.getValue(), problem.getType());
    assertEquals("z", violations.getFirst().getField());
    assertTrue(problem.getStatus() == 400);
  }
}
