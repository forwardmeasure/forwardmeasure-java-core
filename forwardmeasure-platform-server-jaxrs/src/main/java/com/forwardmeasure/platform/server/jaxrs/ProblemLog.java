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

import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.openworkflow.common.model.Violation;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;

/**
 * The one log line for how a request was answered with a problem, the same on every framework: a
 * 5xx at ERROR with the failure's full stack, a refusal an operator should see (403, 409, 412, 423,
 * 429) at WARN, and any other 4xx at INFO. Each names the operation, the problem's status, title,
 * type and detail, the violated fields, and the request's correlation id. It never logs the request
 * body, a header other than the correlation id, a rejected value, or a client error's exception
 * message (Jackson's can quote the body): only that exception's class.
 */
public final class ProblemLog {
  /** The request header that carries the caller's correlation id. */
  public static final String CORRELATION_HEADER = "X-Correlation-ID";

  private static final Set<Integer> OPERATOR_REFUSALS = Set.of(403, 409, 412, 423, 429);

  private ProblemLog() {}

  /**
   * Logs the answer {@code problem} to {@code operation}, e.g. {@code POST /v1/runs}.
   *
   * @param correlationHeader the raw {@value #CORRELATION_HEADER} header, or null
   * @param failure the exception the problem answers, or null
   */
  public static void answered(
      Logger log, String operation, String correlationHeader, Problem problem, Throwable failure) {
    int status = problem.getStatus() == null ? 500 : problem.getStatus();
    String described = operation == null || operation.isBlank() ? "unknown operation" : operation;
    String correlation = correlationId(correlationHeader);
    if (status >= 500) {
      if (PlatformProblemType.UNCLASSIFIED_SERVER_ERROR.getValue().equals(problem.getType())) {
        log.warn(
            "{} answered {} with no problem type of its own: give this status one"
                + " (PlatformProblemType or the product's)",
            described,
            status);
      }
      log.error(
          "{} failed with {} {}: {} (correlation id {})",
          described,
          status,
          problem.getTitle(),
          problem.getDetail(),
          correlation,
          failure);
      return;
    }
    if (status < 400) return;
    if (PlatformProblemType.UNCLASSIFIED_CLIENT_ERROR.getValue().equals(problem.getType())) {
      log.warn(
          "{} answered {} with no problem type of its own: give this status one"
              + " (PlatformProblemType or the product's)",
          described,
          status);
    }
    String format = "{} refused with {} {} (type {}): {}{} (correlation id {}, {})";
    Object[] arguments = {
      described,
      status,
      problem.getTitle(),
      problem.getType(),
      problem.getDetail(),
      violations(problem.getViolations()),
      correlation,
      failure == null ? "no exception" : failure.getClass().getName()
    };
    if (OPERATOR_REFUSALS.contains(status)) log.warn(format, arguments);
    else log.info(format, arguments);
  }

  /**
   * The canonical correlation UUID in {@code headerValue}: "none" when there is none, and "invalid"
   * for anything else, so a client's header text never reaches the log.
   */
  public static String correlationId(String headerValue) {
    if (headerValue == null || headerValue.isBlank()) return "none";
    String trimmed = headerValue.trim();
    try {
      UUID correlationId = UUID.fromString(trimmed);
      if (correlationId.toString().equalsIgnoreCase(trimmed)) return correlationId.toString();
    } catch (IllegalArgumentException invalid) {
      // Not a UUID: reported as "invalid" below; the request contract rejects it on its own.
    }
    return "invalid";
  }

  private static String violations(List<Violation> violations) {
    if (violations == null || violations.isEmpty()) return "";
    return violations.stream()
        .map(
            violation ->
                violation.getField() + " " + violation.getCode() + ": " + violation.getMessage())
        .collect(Collectors.joining("; ", " [", "]"));
  }
}
