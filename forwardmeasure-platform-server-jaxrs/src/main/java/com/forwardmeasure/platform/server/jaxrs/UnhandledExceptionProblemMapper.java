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

import jakarta.annotation.Priority;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Request;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.Provider;

/**
 * {@link AbstractUnhandledExceptionProblemMapper} on a JAX-RS runtime (Quarkus, Spring's Jersey):
 * the request facts come from the contexts JAX-RS gives every provider. Outside a request (built
 * directly, as another mapper's fallback) they are unknown and logged as such.
 */
@Provider
@Priority(Integer.MAX_VALUE)
public class UnhandledExceptionProblemMapper extends AbstractUnhandledExceptionProblemMapper {
  @Context HttpHeaders headers;
  @Context UriInfo uriInfo;
  @Context Request request;

  @Override
  protected String operation() {
    return JaxrsRequests.operation(request, uriInfo);
  }

  @Override
  protected String correlationHeader() {
    return JaxrsRequests.header(headers, ProblemLog.CORRELATION_HEADER);
  }
}
