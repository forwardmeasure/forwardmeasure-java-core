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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.forwardmeasure.openworkflow.common.model.Problem;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Last resort for anything no specific mapper covers, the same on every service and framework. A
 * JAX-RS HTTP error (unknown path, wrong method or media type) keeps its own status as a problem; a
 * body the runtime couldn't bind is the same 400 the Jackson mappers give (Quarkus wraps some
 * binding failures in a bare 400 rather than throwing Jackson's own exception). Only the runtime's
 * own request-reading wrappers are looked through: a Jackson failure wrapped in anything else (e.g.
 * {@code convertValue}'s {@link IllegalArgumentException}) is the server's. Anything else is a 500
 * that says nothing about the server's internals - the cause is logged here instead, with its full
 * stack, the operation and the request's correlation id ({@link ProblemLog}). Every answer is
 * logged, a client error included.
 *
 * <p>A runtime supplies the request facts: {@link UnhandledExceptionProblemMapper} from the JAX-RS
 * contexts, the Micronaut binding from Micronaut's current request.
 */
public abstract class AbstractUnhandledExceptionProblemMapper
    implements ExceptionMapper<Throwable> {
  private static final Logger LOG = LoggerFactory.getLogger(UnhandledExceptionProblemMapper.class);

  @Override
  public Response toResponse(Throwable exception) {
    RequestBodyLimit.BodyTooLargeException tooLarge = RequestBodyLimit.cause(exception);
    if (tooLarge != null) {
      return answered(response(RequestBodyLimit.problem(tooLarge.limit(), (Long) null)), exception);
    }
    JsonProcessingException json = jsonCause(exception);
    if (json != null && JsonBindingProblems.isRequestFault(json)) {
      return answered(JsonBindingProblems.response(json), exception);
    }
    if (exception instanceof WebApplicationException web && web.getResponse() != null) {
      Response response = web.getResponse();
      if (response.hasEntity()) return answered(response, exception);
      if (response.getStatus() < 500) {
        Response.StatusType status = response.getStatusInfo();
        return answered(
            response(
                RequestProblems.httpError(
                    status.getStatusCode(), status.getReasonPhrase(), clientErrorDetail(web))),
            exception);
      }
    }
    return answered(response(RequestProblems.internalError("Unexpected API failure")), exception);
  }

  /**
   * The detail for a client error the runtime or a resource raised: the exception's message, which
   * JAX-RS defaults to e.g. {@code HTTP 404 Not Found}. Null gives that default.
   */
  protected String clientErrorDetail(WebApplicationException exception) {
    return exception.getMessage();
  }

  /** {@code METHOD /path} of the request being answered, or null when it is not known. */
  protected abstract String operation();

  /** The raw {@value ProblemLog#CORRELATION_HEADER} header of that request, or null. */
  protected abstract String correlationHeader();

  private Response answered(Response response, Throwable exception) {
    Problem problem =
        response.getEntity() instanceof Problem entity
            ? entity
            : new Problem()
                .type(RequestProblems.typeOf(response.getStatus()).getValue())
                .status(response.getStatus())
                .title(response.getStatusInfo().getReasonPhrase())
                .detail("a response the resource built itself");
    ProblemLog.answered(LOG, operation(), correlationHeader(), problem, exception);
    return response;
  }

  /**
   * The Jackson failure the runtime raised reading the request: the exception itself, or the cause
   * of the JAX-RS request-reading wrappers ({@link ProcessingException}, {@link
   * WebApplicationException}) around it. Null for anything else.
   */
  private static JsonProcessingException jsonCause(Throwable exception) {
    Throwable current = exception;
    while (current != null) {
      if (current instanceof JsonProcessingException json) return json;
      if (!(current instanceof ProcessingException || current instanceof WebApplicationException)) {
        return null;
      }
      if (current.getCause() == current) return null;
      current = current.getCause();
    }
    return null;
  }

  private static Response response(Problem problem) {
    return Response.status(problem.getStatus())
        .type("application/problem+json")
        .entity(problem)
        .build();
  }
}
