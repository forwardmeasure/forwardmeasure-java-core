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

import com.forwardmeasure.openworkflow.common.model.Problem;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Request;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import org.slf4j.Logger;

/**
 * A JAX-RS mapper that logs the problem it answers with ({@link ProblemLog}). The request facts
 * come from the JAX-RS contexts every runtime gives a provider; a mapper used outside a request (a
 * test, or another mapper delegating to it) logs "unknown operation" instead.
 */
public abstract class JaxrsProblemMapper<E extends Throwable> implements ExceptionMapper<E> {
  @Context HttpHeaders headers;
  @Context UriInfo uriInfo;
  @Context Request request;

  /** Logs {@code response}'s problem for {@code failure} and returns the response unchanged. */
  protected final Response answered(Logger log, Response response, Throwable failure) {
    if (response.getEntity() instanceof Problem problem) {
      ProblemLog.answered(
          log, JaxrsRequests.operation(request, uriInfo), correlationHeader(), problem, failure);
    }
    return response;
  }

  /** The raw correlation header of the request being answered, or null. */
  protected final String correlationHeader() {
    return JaxrsRequests.header(headers, ProblemLog.CORRELATION_HEADER);
  }
}
