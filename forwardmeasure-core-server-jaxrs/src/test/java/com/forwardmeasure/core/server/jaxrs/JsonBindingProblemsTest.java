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
package com.forwardmeasure.core.server.jaxrs;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.core.api.JsonTrees;
import com.forwardmeasure.core.server.jaxrs.ContractModels.Event;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Real Jackson binding failures, with the mapper configured as Quarkus's and Spring Boot's server
 * mappers are (unknown properties ignored), mapped to the contract problem.
 */
class JsonBindingProblemsTest {
  private static final ObjectMapper SERVER_MAPPER =
      JsonTrees.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

  private static final String VALID_FIELDS =
      "\"eventId\":\"6f1c0c1e-7c1a-4f59-9d3a-2d0c1f0b2a11\",\"sequence\":1,"
          + "\"type\":\"STARTED\",\"occurredAt\":\"2026-09-30T00:00:00Z\"";
  private static final String EXECUTION_ID = "\"executionId\":{\"value\":\"e1\"}";

  @Test
  void aValidBodyBinds() {
    assertDoesNotThrow(() -> bind("{" + VALID_FIELDS + "," + EXECUTION_ID + "}"));
  }

  @Test
  void anUnknownFieldIsIgnoredAsOnEveryServer() {
    assertDoesNotThrow(() -> bind("{" + VALID_FIELDS + "," + EXECUTION_ID + ",\"extra\":1}"));
  }

  @Test
  void aMissingRequiredFieldIsNamedByItsJsonName() {
    assertViolation(
        "{" + VALID_FIELDS + "}", "executionId", PlatformViolationCode.REQUIRED.getValue());
  }

  @Test
  void aMissingNestedFieldIsNamedByItsPath() {
    assertViolation(
        "{" + VALID_FIELDS + ",\"executionId\":{}}",
        "executionId.value",
        PlatformViolationCode.REQUIRED.getValue());
  }

  @Test
  void aMissingFieldInAListElementIsNamedByIndex() {
    String body =
        "{" + VALID_FIELDS + "," + EXECUTION_ID + ",\"steps\":[{\"display_name\":\"a\"},{}]}";

    assertViolation(body, "steps[1].display_name", PlatformViolationCode.REQUIRED.getValue());
  }

  @Test
  void aValueOfTheWrongJsonTypeIsReported() {
    assertViolation(
        "{" + VALID_FIELDS + ",\"executionId\":\"x\"}",
        "executionId",
        PlatformViolationCode.WRONG_TYPE.getValue());
    assertViolation(
        "{"
            + VALID_FIELDS.replace("\"sequence\":1", "\"sequence\":true")
            + ","
            + EXECUTION_ID
            + "}",
        "sequence",
        PlatformViolationCode.WRONG_TYPE.getValue());
    assertViolation("[]", RequestProblems.BODY, PlatformViolationCode.WRONG_TYPE.getValue());
  }

  @Test
  void aValueThatDoesNotParseIsAnInvalidValueWithoutEchoingIt() {
    String badUuid = VALID_FIELDS.replace("6f1c0c1e-7c1a-4f59-9d3a-2d0c1f0b2a11", "not-a-uuid");
    String badEnum = VALID_FIELDS.replace("\"STARTED\"", "\"BOGUS\"");
    String badDate = VALID_FIELDS.replace("2026-09-30T00:00:00Z", "yesterday");

    assertViolation(
        "{" + badUuid + "," + EXECUTION_ID + "}",
        "eventId",
        PlatformViolationCode.INVALID_VALUE.getValue());
    assertViolation(
        "{" + badEnum + "," + EXECUTION_ID + "}",
        "type",
        PlatformViolationCode.INVALID_VALUE.getValue());
    assertViolation(
        "{" + badDate + "," + EXECUTION_ID + "}",
        "occurredAt",
        PlatformViolationCode.INVALID_VALUE.getValue());
  }

  @Test
  void aBodyThatIsNotJsonIsReportedAgainstTheBody() {
    assertViolation(
        "{\"eventId\":", RequestProblems.BODY, PlatformViolationCode.NOT_JSON.getValue());
    assertViolation(
        "{\"eventId\" 1}", RequestProblems.BODY, PlatformViolationCode.NOT_JSON.getValue());
  }

  @Test
  void anEmptyBodyIsAMissingBody() {
    assertViolation("", RequestProblems.BODY, PlatformViolationCode.REQUIRED.getValue());
  }

  @Test
  void anUnknownFieldAClosedModelRejectsIsTheClientsFault() {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class,
            () -> SERVER_MAPPER.readValue("{\"name\":\"a\",\"extra\":1}", Closed.class));

    Problem problem = JsonBindingProblems.problem(failure);

    assertEquals(400, problem.getStatus());
    assertEquals("extra", problem.getViolations().getFirst().getField());
    assertEquals(
        PlatformViolationCode.UNKNOWN_FIELD.getValue(),
        problem.getViolations().getFirst().getCode());
  }

  @Test
  void aModelJacksonCannotBindIsTheServersFaultNotTheClients() {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class, () -> SERVER_MAPPER.readValue("{}", Unbindable.class));

    Problem problem = JsonBindingProblems.problem(failure);

    assertEquals(500, problem.getStatus());
    assertEquals("Internal Server Error", problem.getTitle());
  }

  @Test
  void aResponseJacksonCannotWriteIsTheServersFaultNotTheClients() {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class,
            () -> SERVER_MAPPER.writeValueAsString(new Unwritable()));

    assertEquals(500, JsonBindingProblems.problem(failure).getStatus());
  }

  @Test
  void aResponseGetterRefusingNullIsTheServersFaultNotA400BadRequest() {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class,
            () -> SERVER_MAPPER.writeValueAsString(new UnwritableNullField()));

    assertEquals(500, JsonBindingProblems.problem(failure).getStatus());
  }

  /**
   * The server converting JSON it already holds ({@code convertValue}, which wraps Jackson's
   * failure in an {@link IllegalArgumentException}) is its own fault: a 500 logged as an error with
   * the cause, never a 400 that blames the caller.
   */
  @Test
  void aConvertValueFailureIsTheServersFaultAnsweredAs500AndLoggedAsAnError() {
    IllegalArgumentException failure =
        assertThrows(
            IllegalArgumentException.class,
            () -> SERVER_MAPPER.convertValue(storedEvent(), Event.class));

    assertEquals(
        500, JsonBindingProblems.problem((JsonProcessingException) failure.getCause()).getStatus());
    List<ILoggingEvent> logged =
        logged(
            () -> {
              try (Response response = new UnhandledExceptionProblemMapper().toResponse(failure)) {
                Problem problem = (Problem) response.getEntity();
                assertEquals(500, response.getStatus());
                assertEquals("Internal Server Error", problem.getTitle());
                assertEquals("Unexpected API failure", problem.getDetail());
                assertEquals(List.of(), problem.getViolations());
              }
              return null;
            });

    assertEquals(1, logged.size(), logged::toString);
    assertEquals(Level.ERROR, logged.getFirst().getLevel());
    assertEquals(
        IllegalArgumentException.class.getName(),
        logged.getFirst().getThrowableProxy().getClassName());
  }

  /** The same for a stored tree ({@code treeToValue}), which throws Jackson's exception itself. */
  @Test
  void aTreeToValueFailureIsTheServersFault() {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class,
            () -> SERVER_MAPPER.treeToValue(SERVER_MAPPER.valueToTree(storedEvent()), Event.class));

    assertEquals(500, JsonBindingProblems.problem(failure).getStatus());
  }

  /** The request body the runtime couldn't bind, as it raises it, is still the caller's 400. */
  @Test
  void aRequestBodyFailureIsStillTheCallersBadRequest() {
    JsonProcessingException failure =
        assertThrows(JsonProcessingException.class, () -> bind("{" + VALID_FIELDS + "}"));
    UnhandledExceptionProblemMapper mapper = new UnhandledExceptionProblemMapper();

    for (Throwable raised :
        List.of(failure, new WebApplicationException(failure, Response.Status.BAD_REQUEST))) {
      List<ILoggingEvent> logged =
          logged(
              () -> {
                try (Response response = mapper.toResponse(raised)) {
                  Problem problem = (Problem) response.getEntity();
                  assertEquals(400, response.getStatus());
                  var violation = problem.getViolations().getFirst();
                  assertEquals(
                      List.of("executionId", PlatformViolationCode.REQUIRED.getValue()),
                      List.of(violation.getField(), violation.getCode()));
                }
                return null;
              });
      assertEquals(Level.INFO, logged.getFirst().getLevel());
    }
  }

  /** An event as the server stored it, with an event id that is no UUID. */
  private static Map<String, Object> storedEvent() {
    return Map.of(
        "eventId", "not-a-uuid",
        "executionId", Map.of("value", "e1"),
        "sequence", 1,
        "type", "STARTED",
        "occurredAt", "2026-09-30T00:00:00Z");
  }

  /** What the unhandled-exception mapper logs while {@code action} runs. */
  private static List<ILoggingEvent> logged(Supplier<?> action) {
    Logger logger = (Logger) LoggerFactory.getLogger(UnhandledExceptionProblemMapper.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      action.get();
      return List.copyOf(appender.list);
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  /** A closed schema, as FEI's generated models reject what they don't declare. */
  static final class Closed {
    public String name;

    @com.fasterxml.jackson.annotation.JsonAnySetter
    void reject(String field, Object value)
        throws com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException {
      throw new com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException(
          null, "Unrecognized field \"" + field + "\"", null, Closed.class, field, null);
    }
  }

  /** Two creators - Jackson can't choose, a fault in the model rather than the request. */
  static final class Unbindable {
    @com.fasterxml.jackson.annotation.JsonCreator
    Unbindable(@com.fasterxml.jackson.annotation.JsonProperty("a") String a) {}

    @com.fasterxml.jackson.annotation.JsonCreator
    Unbindable(@com.fasterxml.jackson.annotation.JsonProperty("b") Integer b) {}
  }

  static final class Unwritable {
    public String getValue() {
      throw new IllegalStateException("boom");
    }
  }

  static final class UnwritableNullField {
    public String getReleaseVersion() {
      return Objects.requireNonNull(null, "release_version");
    }
  }

  /** A request model that isn't generated: a record that refuses a null argument by name. */
  record Launch(String correlationId, Spec spec) {
    Launch {
      Objects.requireNonNull(spec, "spec");
    }
  }

  record Spec(String name) {
    Spec {
      Objects.requireNonNull(name, "name");
    }
  }

  @Test
  void anArgumentARecordRefusesAsNullIsRequired() {
    assertRequired("{\"correlationId\":\"c\"}", "spec");
  }

  @Test
  void anArgumentANestedRecordRefusesAsNullIsNamedByItsPath() {
    assertRequired("{\"correlationId\":\"c\",\"spec\":{}}", "spec.name");
  }

  @Test
  void aNullForAnOptionalNonNullableGeneratedFieldIsBadRequestAndLoggedWithCause() {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class,
            () ->
                SERVER_MAPPER.readValue(
                    "{\"evidence_weights\":null}",
                    com.forwardmeasure.core.api.model.MatchingSettings.class));

    List<ILoggingEvent> logged =
        logged(
            () -> {
              try (Response response = new UnhandledExceptionProblemMapper().toResponse(failure)) {
                Problem problem = (Problem) response.getEntity();
                assertEquals(400, response.getStatus());
                assertEquals(1, problem.getViolations().size(), problem::toString);
                var violation = problem.getViolations().getFirst();
                assertEquals("evidence_weights", violation.getField());
                assertEquals(PlatformViolationCode.INVALID_VALUE.getValue(), violation.getCode());
              }
              return null;
            });

    assertEquals(1, logged.size(), logged::toString);
    assertEquals(Level.INFO, logged.getFirst().getLevel());
    String formatted = logged.getFirst().getFormattedMessage();
    org.junit.jupiter.api.Assertions.assertTrue(formatted.contains("evidence_weights"), formatted);
    org.junit.jupiter.api.Assertions.assertTrue(
        formatted.contains(failure.getClass().getName()), formatted);
  }

  private static void assertRequired(String body, String field) {
    JsonProcessingException failure =
        assertThrows(
            JsonProcessingException.class, () -> SERVER_MAPPER.readValue(body, Launch.class));

    Problem problem = JsonBindingProblems.problem(failure);

    assertEquals(400, problem.getStatus(), failure::getMessage);
    assertEquals(1, problem.getViolations().size(), problem::toString);
    var violation = problem.getViolations().get(0);
    assertEquals(
        List.of(field, PlatformViolationCode.REQUIRED.getValue()),
        List.of(violation.getField(), violation.getCode()));
  }

  private static void bind(String body) throws JsonProcessingException {
    SERVER_MAPPER.readValue(body, Event.class);
  }

  private static void assertViolation(String body, String field, String message) {
    JsonProcessingException failure = assertThrows(JsonProcessingException.class, () -> bind(body));

    Problem problem = JsonBindingProblems.problem(failure);

    assertEquals(400, problem.getStatus(), failure::getMessage);
    assertEquals("Bad Request", problem.getTitle());
    assertEquals(1, problem.getViolations().size(), problem::toString);
    var violation = problem.getViolations().get(0);
    assertEquals(List.of(field, message), List.of(violation.getField(), violation.getCode()));
    assertEquals(null, violation.getRejectedValue());
  }
}
