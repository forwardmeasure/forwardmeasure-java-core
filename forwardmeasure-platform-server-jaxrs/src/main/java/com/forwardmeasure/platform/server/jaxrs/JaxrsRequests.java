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

import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Request;
import jakarta.ws.rs.core.UriInfo;

/**
 * Reads the request a JAX-RS provider is answering from its injected contexts. A context that is
 * absent (no injection) or unusable (no request active) gives null, never a failure: describing a
 * failure must not replace it.
 */
public final class JaxrsRequests {
  private JaxrsRequests() {}

  /** {@code METHOD /path}, e.g. {@code POST /v1/runs}, or null when no request is known. */
  public static String operation(Request request, UriInfo uriInfo) {
    try {
      if (request == null || uriInfo == null) return null;
      String path = uriInfo.getPath();
      return request.getMethod() + " " + (path.startsWith("/") ? path : "/" + path);
    } catch (RuntimeException outsideRequest) {
      return "unknown operation (" + outsideRequest.getClass().getSimpleName() + ")";
    }
  }

  /** The first value of header {@code name}, or null. */
  public static String header(HttpHeaders headers, String name) {
    try {
      return headers == null ? null : headers.getHeaderString(name);
    } catch (RuntimeException outsideRequest) {
      return null;
    }
  }
}
