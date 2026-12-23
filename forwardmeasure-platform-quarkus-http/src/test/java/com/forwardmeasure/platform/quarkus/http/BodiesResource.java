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
package com.forwardmeasure.platform.quarkus.http;

import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.model.JsonDocumentValue;
import io.smallrye.common.annotation.NonBlocking;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** The routes of QuarkusRequestBodyLimitAppTest's application, bound as a service binds them. */
@Path("/v1/bodies")
public class BodiesResource {
  /** Binds a JSON body on a worker thread (Quarkus REST's default for a blocking method). */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.TEXT_PLAIN)
  public String bind(Problem body) {
    return body.getDetail();
  }

  /** Binds a JSON body read on the event loop first (Quarkus REST's non-blocking input). */
  @POST
  @Path("/non-blocking")
  @NonBlocking
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.TEXT_PLAIN)
  public String bindOnTheEventLoop(Problem body) {
    return body.getDetail();
  }

  @POST
  @Path("/document")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.TEXT_PLAIN)
  public String key(JsonDocumentValue document) {
    return document.getValueJson().keySet().iterator().next();
  }

  /** Answers {@code bytes} bytes after {@code millis} of work, writing nothing before. */
  @GET
  @Path("/slow")
  @Produces(MediaType.TEXT_PLAIN)
  public String slow(@QueryParam("millis") long millis, @QueryParam("bytes") int bytes)
      throws InterruptedException {
    Thread.sleep(millis);
    return "a".repeat(bytes);
  }
}
