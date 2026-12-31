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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.forwardmeasure.core.api.JsonBindingViolation;
import com.forwardmeasure.core.api.JsonReadPolicy;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import jakarta.ws.rs.core.Response;
import java.util.List;

/**
 * A request body Jackson couldn't bind to the contract's model, as the same problem bean validation
 * produces ({@link RequestProblems}). Jackson's path names each field as the client wrote it, the
 * missing property included when a required one is absent. Every framework binds bodies with
 * Jackson (Micronaut included - see forwardmeasure-platform-micronaut-validation's {@code
 * JacksonRequestBodyReader}), so this is the one mapping for all of them. No rejected value: the
 * field names the input, and what Jackson can recover of it varies with the failure.
 *
 * <p>Which field and code is {@link JsonBindingViolation}'s answer, shared with code that reads
 * part of a request itself. Jackson raises the same exception types for the server's own faults - a
 * model it can't bind at all, a response it can't write, JSON the server already holds that it
 * converts itself ({@code convertValue}, {@code treeToValue}) - and those stay a 500.
 */
public final class JsonBindingProblems {
  // The message of a body past JsonReadLimits' guards (Jackson does not say which one it was).
  static final String PAST_READ_LIMITS =
      "Nests deeper than "
          + JsonReadPolicy.MAX_NESTING_DEPTH
          + " levels, or holds a number of more than "
          + JsonReadPolicy.MAX_NUMBER_LENGTH
          + " characters";

  private JsonBindingProblems() {}

  /**
   * The response every framework's Jackson binding-failure mapper returns. The mapper logs it
   * ({@link ProblemLog}), a server-side failure with its stack.
   */
  public static Response response(JsonProcessingException exception) {
    return response(problem(exception));
  }

  /**
   * The response for a failure Jackson raised reading a request body, where the caller knows it
   * read the body (a body reader): as {@link #response}, and a body past one of the guards {@link
   * JsonReadLimits} keeps is the 400 {@link #bodyProblem} gives.
   */
  public static Response bodyResponse(JsonProcessingException exception) {
    return response(bodyProblem(exception));
  }

  private static Response response(Problem problem) {
    return Response.status(problem.getStatus())
        .type("application/problem+json")
        .entity(problem)
        .build();
  }

  /**
   * The problem for a failure Jackson raised reading a request body: a body that nests deeper or
   * holds a longer number than {@link JsonReadLimits} allows is a 400 whose one violation, code
   * {@code invalid_value}, names where Jackson stopped (the body itself when Jackson gives no path)
   * and the two guards. Jackson raises that refusal with no parser to tell where it was reading, so
   * only the caller knows it was the request; anything else is {@link #problem}.
   */
  public static Problem bodyProblem(JsonProcessingException exception) {
    if (JsonReadLimits.refusal(exception) == null) return problem(exception);
    String field =
        exception instanceof JsonMappingException mapping
            ? field(mapping.getPath())
            : RequestProblems.BODY;
    return RequestProblems.badRequest(
        List.of(
            RequestProblems.violation(
                field, PlatformViolationCode.INVALID_VALUE, PAST_READ_LIMITS, null)));
  }

  public static Problem problem(JsonProcessingException exception) {
    return JsonBindingViolation.of(exception)
        .map(violation -> single(violation.field(), violation.code()))
        .orElseGet(() -> RequestProblems.internalError("Unexpected failure processing JSON"));
  }

  /** As {@link JsonBindingViolation#isRequestFault}. */
  static boolean isRequestFault(JsonProcessingException exception) {
    return JsonBindingViolation.isRequestFault(exception);
  }

  private static Problem single(String field, PlatformViolationCode code) {
    return RequestProblems.badRequest(List.of(RequestProblems.violation(field, code, null)));
  }

  /** As {@link JsonBindingViolation#field}. */
  static String field(List<JsonMappingException.Reference> path) {
    return JsonBindingViolation.field(path);
  }
}
