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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.JsonTrees;
import com.forwardmeasure.platform.server.jaxrs.ProblemLog;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import com.forwardmeasure.platform.server.jaxrs.RequestProblems;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.exceptions.ContentLengthExceededException;
import io.micronaut.http.server.HttpServerConfiguration;
import io.micronaut.http.server.exceptions.ContentLengthExceededHandler;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A body past the platform's limit ({@link RequestBodyLimit}, which {@link
 * MicronautRequestBodyLimit} gives Micronaut), declared or still arriving: the platform's typed 413
 * problem naming the setting, as Quarkus and Spring answer, instead of Micronaut's own error body.
 * The problem is written as JSON here, so a service needs no serialization set up for it.
 */
@Singleton
@Produces("application/problem+json")
@Replaces(ContentLengthExceededHandler.class)
public class MicronautContentLengthExceededProblemHandler
    implements ExceptionHandler<ContentLengthExceededException, HttpResponse<String>> {
  private static final Logger LOG =
      LoggerFactory.getLogger(MicronautContentLengthExceededProblemHandler.class);
  private static final ObjectMapper MAPPER = JsonTrees.mapper();

  private final long limit;

  @Inject
  public MicronautContentLengthExceededProblemHandler(HttpServerConfiguration configuration) {
    this(configuration.getMaxRequestSize());
  }

  MicronautContentLengthExceededProblemHandler(long limit) {
    this.limit = limit;
  }

  @Override
  @SuppressWarnings("rawtypes") // ExceptionHandler.handle declares a raw HttpRequest
  public HttpResponse<String> handle(
      HttpRequest request, ContentLengthExceededException exception) {
    String declared = request == null ? null : request.getHeaders().get(HttpHeaders.CONTENT_LENGTH);
    String correlation =
        request == null ? null : request.getHeaders().get(ProblemLog.CORRELATION_HEADER);
    Problem problem =
        RequestProblems.withCorrelation(RequestBodyLimit.problem(limit, declared), correlation);
    ProblemLog.answered(
        LOG,
        request == null ? null : request.getMethodName() + " " + request.getPath(),
        correlation,
        problem,
        exception);
    String body;
    try {
      body = MAPPER.writeValueAsString(problem);
    } catch (JsonProcessingException unwritable) {
      LOG.error("The request-body problem could not be written as JSON", unwritable);
      body = "";
    }
    var response =
        HttpResponse.<String>status(HttpStatus.REQUEST_ENTITY_TOO_LARGE)
            .contentType("application/problem+json")
            .body(body);
    if (problem.getCorrelationId() != null) {
      response.header("X-Correlation-ID", problem.getCorrelationId().toString());
    }
    return response;
  }

  /** The problem this handler writes, read back (for tests). */
  static Problem read(String body) throws JsonProcessingException {
    return MAPPER.readValue(body, Problem.class);
  }
}
