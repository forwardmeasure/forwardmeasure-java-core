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
package com.forwardmeasure.core.api;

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
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What is wrong with JSON a client sent that Jackson couldn't bind to the contract's model: the
 * field, as the client wrote it (the missing property included when a required one is absent), and
 * the violation code. A body binding's problem mapper ({@code JsonBindingProblems}) reports it as
 * the request's 400, and so does code that reads a part of a request itself, such as one part of a
 * multipart upload, prefixing the part's name.
 *
 * <p>Jackson raises the same exception types for the server's own faults - a model it can't bind at
 * all, a response it can't write, JSON the server already holds that it converts itself ({@code
 * convertValue}, {@code treeToValue}) - and for those there is no violation: they stay a 500.
 *
 * @param field e.g. {@code steps[2].display_name}; {@link #BODY} when Jackson gives no path
 * @param code what is wrong with it
 */
public record JsonBindingViolation(String field, PlatformViolationCode code) {

  /** The field of a violation that concerns the whole body, not one member of it. */
  public static final String BODY = "body";

  // Jackson reports a required (creator) property that's absent or null only through its message.
  private static final List<String> MISSING_REQUIRED =
      List.of("Missing required creator property", "Null value for creator property");
  // An empty body - absent, as Quarkus's and Jersey's readers treat it before this is reached.
  private static final String NO_CONTENT = "No content to map due to end-of-input";
  private static final Pattern ARGUMENT_NAME = Pattern.compile("[A-Za-z0-9_$-]+");

  public JsonBindingViolation {
    Objects.requireNonNull(field, "field");
    Objects.requireNonNull(code, "code");
  }

  /**
   * The violation in JSON a client sent, or empty when the failure is the server's own (see {@link
   * #isRequestFault}).
   */
  public static Optional<JsonBindingViolation> of(JsonProcessingException exception) {
    UnrecognizedPropertyException wrapped = wrappedUnknownField(exception);
    if (wrapped != null) {
      String field =
          exception instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()
              ? field(mapping.getPath())
              : wrapped.getPropertyName();
      return Optional.of(new JsonBindingViolation(field, PlatformViolationCode.UNKNOWN_FIELD));
    }
    if (!isRequestFault(exception)) {
      return Optional.empty();
    }
    if (!(exception instanceof JsonMappingException mapping)) {
      return Optional.of(new JsonBindingViolation(BODY, PlatformViolationCode.NOT_JSON));
    }
    String field = field(mapping.getPath());
    if (mapping instanceof UnrecognizedPropertyException) {
      return Optional.of(new JsonBindingViolation(field, PlatformViolationCode.UNKNOWN_FIELD));
    }
    if (mapping instanceof InvalidFormatException) {
      return Optional.of(new JsonBindingViolation(field, PlatformViolationCode.INVALID_VALUE));
    }
    if (mapping instanceof MismatchedInputException) {
      String message = mapping.getOriginalMessage() == null ? "" : mapping.getOriginalMessage();
      boolean missing =
          message.startsWith(NO_CONTENT) || MISSING_REQUIRED.stream().anyMatch(message::startsWith);
      return Optional.of(
          new JsonBindingViolation(
              field, missing ? PlatformViolationCode.REQUIRED : PlatformViolationCode.WRONG_TYPE));
    }
    if (mapping instanceof ValueInstantiationException) {
      String argument = refusedNullArgument(mapping);
      if (argument != null) {
        String required = BODY.equals(field) ? argument : field + "." + argument;
        return Optional.of(new JsonBindingViolation(required, PlatformViolationCode.REQUIRED));
      }
    }
    String refusedSetter = refusedNullArgument(mapping);
    if (refusedSetter != null) {
      String target =
          BODY.equals(field)
              ? refusedSetter
              : (field.endsWith("." + refusedSetter) || field.equals(refusedSetter)
                  ? field
                  : field + "." + refusedSetter);
      return Optional.of(new JsonBindingViolation(target, PlatformViolationCode.INVALID_VALUE));
    }
    return Optional.of(new JsonBindingViolation(field, PlatformViolationCode.INVALID_VALUE));
  }

  /**
   * Whether the JSON the client sent is at fault: raised while reading the request, never a model
   * Jackson can't bind ({@link InvalidDefinitionException}), a failure writing a response, or a
   * failure reading data already in memory - a tree ({@code treeToValue}) or a token buffer ({@code
   * convertValue}), which is the server's own data, not the request stream.
   */
  public static boolean isRequestFault(JsonProcessingException exception) {
    if (exception instanceof InvalidDefinitionException) return false;
    if (readsDataInMemory(exception.getProcessor())) return false;
    if (exception instanceof StreamReadException) return true;
    return exception instanceof JsonMappingException mapping
        && mapping.getProcessor() instanceof JsonParser;
  }

  /** e.g. {@code steps[2].display_name}; {@link #BODY} when Jackson gives no path. */
  public static String field(List<JsonMappingException.Reference> path) {
    StringBuilder field = new StringBuilder();
    for (JsonMappingException.Reference reference : path) {
      if (reference.getFieldName() != null) {
        if (!field.isEmpty()) field.append('.');
        field.append(reference.getFieldName());
      } else if (reference.getIndex() >= 0) {
        field.append('[').append(reference.getIndex()).append(']');
      }
    }
    return field.isEmpty() ? BODY : field.toString();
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
   * Jackson's parsers over data already in memory: {@link TreeTraversingParser} and {@code
   * TokenBuffer.Parser} (a protected class, so recognised as the parser {@link TokenBuffer} nests).
   */
  private static boolean readsDataInMemory(Object processor) {
    return processor instanceof TreeTraversingParser
        || (processor instanceof JsonParser parser
            && parser.getClass().getEnclosingClass() == TokenBuffer.class);
  }
}
