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

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.exc.StreamReadException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.InvalidDefinitionException;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.exc.ValueInstantiationException;
import com.fasterxml.jackson.databind.node.TreeTraversingParser;
import com.fasterxml.jackson.databind.util.TokenBuffer;
import com.forwardmeasure.core.api.JsonReadPolicy;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A request body Jackson couldn't bind to the contract's model, as the same problem bean validation
 * produces ({@link RequestProblems}). Jackson's path names each field as the client wrote it, the
 * missing property included when a required one is absent. Every framework binds bodies with
 * Jackson (Micronaut included - see forwardmeasure-platform-micronaut-validation's {@code
 * JacksonRequestBodyReader}), so this is the one mapping for all of them. No rejected value: the
 * field names the input, and what Jackson can recover of it varies with the failure.
 *
 * <p>Jackson raises the same exception types for the server's own faults - a model it can't bind at
 * all, a response it can't write, JSON the server already holds that it converts itself ({@code
 * convertValue}, {@code treeToValue}) - and those stay a 500.
 */
public final class JsonBindingProblems {
  // Jackson reports a required (creator) property that's absent or null only through its message.
  private static final List<String> MISSING_REQUIRED =
      List.of("Missing required creator property", "Null value for creator property");
  // An empty body - absent, as Quarkus's and Jersey's readers treat it before this is reached.
  private static final String NO_CONTENT = "No content to map due to end-of-input";
  private static final Pattern ARGUMENT_NAME = Pattern.compile("[A-Za-z0-9_$-]+");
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
    UnrecognizedPropertyException wrapped = wrappedUnknownField(exception);
    if (wrapped != null) {
      String field =
          exception instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()
              ? field(mapping.getPath())
              : wrapped.getPropertyName();
      return single(field, PlatformViolationCode.UNKNOWN_FIELD);
    }
    if (!isRequestFault(exception)) {
      return RequestProblems.internalError("Unexpected failure processing JSON");
    }
    if (!(exception instanceof JsonMappingException mapping)) {
      return single(RequestProblems.BODY, PlatformViolationCode.NOT_JSON);
    }
    String field = field(mapping.getPath());
    if (mapping instanceof UnrecognizedPropertyException) {
      return single(field, PlatformViolationCode.UNKNOWN_FIELD);
    }
    if (mapping instanceof InvalidFormatException) {
      return single(field, PlatformViolationCode.INVALID_VALUE);
    }
    if (mapping instanceof MismatchedInputException) {
      String message = mapping.getOriginalMessage() == null ? "" : mapping.getOriginalMessage();
      boolean missing =
          message.startsWith(NO_CONTENT) || MISSING_REQUIRED.stream().anyMatch(message::startsWith);
      return single(
          field, missing ? PlatformViolationCode.REQUIRED : PlatformViolationCode.WRONG_TYPE);
    }
    if (mapping instanceof ValueInstantiationException) {
      String argument = refusedNullArgument(mapping);
      if (argument != null) {
        String required = RequestProblems.BODY.equals(field) ? argument : field + "." + argument;
        return single(required, PlatformViolationCode.REQUIRED);
      }
    }
    String refusedSetter = refusedNullArgument(mapping);
    if (refusedSetter != null) {
      String target =
          RequestProblems.BODY.equals(field)
              ? refusedSetter
              : (field.endsWith("." + refusedSetter) || field.equals(refusedSetter)
                  ? field
                  : field + "." + refusedSetter);
      return single(target, PlatformViolationCode.INVALID_VALUE);
    }
    return single(field, PlatformViolationCode.INVALID_VALUE);
  }

  /**
   * The argument a record or constructor refused as null, by name - {@code
   * Objects.requireNonNull(spec, "spec")} - which is how a model that isn't generated from the
   * contract (e.g. forwardmeasure-data-streaming's request records) says a required field is
   * missing. Null for any other construction failure.
   */
  private static String refusedNullArgument(JsonMappingException exception) {
    if (exception.getCause() instanceof NullPointerException refused
        && refused.getMessage() != null
        && ARGUMENT_NAME.matcher(refused.getMessage()).matches()) {
      return refused.getMessage();
    }
    return null;
  }

  /**
   * An unknown field a model rejected itself - a closed schema's {@code @JsonAnySetter} throwing
   * {@link UnrecognizedPropertyException} - which Jackson rethrows wrapped, without the parser, so
   * {@link #isRequestFault} alone would call it the server's fault. Null otherwise.
   */
  private static UnrecognizedPropertyException wrappedUnknownField(
      JsonProcessingException exception) {
    if (exception instanceof UnrecognizedPropertyException) return null;
    for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof UnrecognizedPropertyException unknown) return unknown;
      if (cause == cause.getCause()) break;
    }
    return null;
  }

  /**
   * Whether the JSON the client sent is at fault: raised while reading the request, never a model
   * Jackson can't bind ({@link InvalidDefinitionException}), a failure writing a response, or a
   * failure reading data already in memory - a tree ({@code treeToValue}) or a token buffer ({@code
   * convertValue}), which is the server's own data, not the request stream.
   */
  static boolean isRequestFault(JsonProcessingException exception) {
    if (exception instanceof InvalidDefinitionException) return false;
    if (readsDataInMemory(exception.getProcessor())) return false;
    if (exception instanceof StreamReadException) return true;
    return exception instanceof JsonMappingException mapping
        && mapping.getProcessor() instanceof JsonParser;
  }

  /**
   * Jackson's parsers over data already in memory: {@link TreeTraversingParser} and {@code
   * TokenBuffer.Parser} (a protected class, so recognised as the parser {@link TokenBuffer} nests).
   */
  private static boolean readsDataInMemory(Object processor) {
    return processor instanceof TreeTraversingParser
        || (processor instanceof JsonParser parser
            && parser.getClass().getEnclosingClass() == TokenBuffer.class);
  }

  private static Problem single(String field, PlatformViolationCode code) {
    return RequestProblems.badRequest(List.of(RequestProblems.violation(field, code, null)));
  }

  /** e.g. {@code steps[2].display_name}; {@code body} when Jackson gives no path. */
  static String field(List<JsonMappingException.Reference> path) {
    StringBuilder field = new StringBuilder();
    for (JsonMappingException.Reference reference : path) {
      if (reference.getFieldName() != null) {
        if (!field.isEmpty()) field.append('.');
        field.append(reference.getFieldName());
      } else if (reference.getIndex() >= 0) {
        field.append('[').append(reference.getIndex()).append(']');
      }
    }
    return field.isEmpty() ? RequestProblems.BODY : field.toString();
  }
}
