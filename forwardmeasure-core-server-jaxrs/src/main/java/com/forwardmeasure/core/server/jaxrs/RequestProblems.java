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

import com.forwardmeasure.core.api.JsonBindingViolation;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.openworkflow.common.model.Violation;
import jakarta.ws.rs.core.Response;
import java.time.temporal.TemporalAccessor;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The one RFC 9457 problem for a request that breaks the API contract, whichever check caught it -
 * JSON binding or bean validation - and on whichever framework: a 400 of type {@code
 * urn:forwardmeasure:platform:bad-request} whose {@code violations} name each offending input as
 * the client wrote it, with the same code and message for the same fault. A caller decides on the
 * type and each violation's code ({@link PlatformViolationCode}); the messages are for people.
 */
public final class RequestProblems {

  /** The field name for the request body as a whole. */
  public static final String BODY = JsonBindingViolation.BODY;

  private static final int MAX_REJECTED_VALUE_LENGTH = 256;

  private RequestProblems() {}

  public static Problem badRequest(List<Violation> violations) {
    return new Problem()
        .type(PlatformProblemType.BAD_REQUEST.getValue())
        .title("Bad Request")
        .status(400)
        .detail("The request does not satisfy the API contract.")
        .violations(
            violations.stream()
                .sorted(
                    Comparator.comparing(Violation::getField)
                        .thenComparing(Violation::getCode)
                        .thenComparing(Violation::getMessage))
                .toList());
  }

  /** The problem of {@code type}, with its status's reason phrase as its title. */
  public static Problem of(PlatformProblemType type, int status, String detail) {
    Response.Status known = Response.Status.fromStatusCode(status);
    return new Problem()
        .type(type.getValue())
        .title(known == null ? "HTTP " + status : known.getReasonPhrase())
        .status(status)
        .detail(detail);
  }

  /**
   * An HTTP error the runtime raised before the request reached a resource (no such path, a
   * parameter it couldn't convert), with the detail JAX-RS gives it: {@code HTTP 404 Not Found}.
   */
  public static Problem httpError(int status) {
    Response.Status known = Response.Status.fromStatusCode(status);
    return httpError(status, known == null ? "" : known.getReasonPhrase(), null);
  }

  /**
   * As {@link #httpError(int)}, with the runtime's reason phrase and detail when it has them. Its
   * type is the platform's for that status ({@link #typeOf}).
   */
  public static Problem httpError(int status, String reason, String detail) {
    String title = reason == null || reason.isBlank() ? "HTTP " + status : reason;
    return new Problem()
        .type(typeOf(status).getValue())
        .title(title)
        .status(status)
        .detail(detail != null ? detail : ("HTTP " + status + " " + nullToEmpty(reason)).trim());
  }

  /**
   * The platform's problem type for a status the HTTP runtime raised by itself, for which no
   * product names a more particular error. A status without one of its own is unclassified, client
   * or server, and {@link ProblemLog} warns of each so it can be given one.
   */
  public static PlatformProblemType typeOf(int status) {
    return switch (status) {
      case 400 -> PlatformProblemType.BAD_REQUEST;
      case 401 -> PlatformProblemType.AUTHENTICATION_REQUIRED;
      case 403 -> PlatformProblemType.ACCESS_DENIED;
      case 404 -> PlatformProblemType.NOT_FOUND;
      case 405 -> PlatformProblemType.METHOD_NOT_ALLOWED;
      case 406 -> PlatformProblemType.NOT_ACCEPTABLE;
      case 408 -> PlatformProblemType.REQUEST_TIMEOUT;
      case 413 -> PlatformProblemType.PAYLOAD_TOO_LARGE;
      case 415 -> PlatformProblemType.UNSUPPORTED_MEDIA_TYPE;
      case 416 -> PlatformProblemType.RANGE_NOT_SATISFIABLE;
      case 429 -> PlatformProblemType.TOO_MANY_REQUESTS;
      case 500 -> PlatformProblemType.INTERNAL_ERROR;
      case 501 -> PlatformProblemType.NOT_IMPLEMENTED;
      case 502 -> PlatformProblemType.BAD_GATEWAY;
      case 503 -> PlatformProblemType.SERVICE_UNAVAILABLE;
      case 504 -> PlatformProblemType.GATEWAY_TIMEOUT;
      default ->
          status < 500
              ? PlatformProblemType.UNCLASSIFIED_CLIENT_ERROR
              : PlatformProblemType.UNCLASSIFIED_SERVER_ERROR;
    };
  }

  /** The server's own failure, which says nothing of its internals. */
  public static Problem internalError(String detail) {
    return of(PlatformProblemType.INTERNAL_ERROR, 500, detail);
  }

  /** Adds a canonical request correlation UUID without ever reflecting an invalid header value. */
  public static Problem withCorrelation(Problem problem, String headerValue) {
    if (headerValue == null) return problem;
    try {
      UUID correlationId = UUID.fromString(headerValue);
      if (correlationId.toString().equalsIgnoreCase(headerValue)) {
        problem.setCorrelationId(correlationId);
      }
    } catch (IllegalArgumentException ignored) {
      // A malformed correlation header is handled by the request contract once authentication
      // passes.
    }
    return problem;
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  /** A violation of the request contract, with the platform's message for its code. */
  public static Violation violation(String field, PlatformViolationCode code, Object rejected) {
    return violation(field, code, message(code), rejected);
  }

  /** A violation of the request contract, with a message of its own (bean validation's). */
  public static Violation violation(
      String field, PlatformViolationCode code, String message, Object rejected) {
    return violation(field, code.getValue(), message, rejected);
  }

  /**
   * A violation with one of the answering product's own codes: {@code code} is the value of a
   * generated enum constant of the product's contract, never a literal.
   */
  public static Violation violation(String field, String code, String message, Object rejected) {
    return new Violation()
        .field(field)
        .code(code)
        .message(message)
        .rejectedValue(rejectedValue(rejected));
  }

  /** The platform's message for a request-contract violation, for people. */
  public static String message(PlatformViolationCode code) {
    return switch (code) {
      case REQUIRED -> "must not be null";
      case NOT_JSON -> "is not valid JSON";
      case WRONG_TYPE -> "has the wrong type";
      case UNKNOWN_FIELD -> "is not a recognized field";
      case INVALID_VALUE -> "has an invalid value";
      case PATTERN_MISMATCH -> "does not match the required pattern";
      case SIZE_OUT_OF_RANGE -> "has a size outside the allowed range";
      case VALUE_OUT_OF_RANGE -> "is outside the allowed range";
      case INVALID_CURSOR -> "is not a cursor this listing issued";
    };
  }

  /** Scalar values only - never an object's toString, which could echo a whole request body. */
  static String rejectedValue(Object value) {
    if (!(value instanceof CharSequence
        || value instanceof Number
        || value instanceof Boolean
        || value instanceof Enum<?>
        || value instanceof UUID
        || value instanceof TemporalAccessor)) {
      return null;
    }
    String text = String.valueOf(value);
    return text.length() <= MAX_REJECTED_VALUE_LENGTH
        ? text
        : text.substring(0, MAX_REJECTED_VALUE_LENGTH);
  }
}
