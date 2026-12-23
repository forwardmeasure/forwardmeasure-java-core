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
package com.forwardmeasure.platform.quarkus.security;

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** A service's resources, for QuarkusSecurityProblemsAppTest: what each path allows is its own. */
@Path("/")
public class SecuredResource {
  @GET
  @Path("v1/entities")
  @Produces(MediaType.TEXT_PLAIN)
  public String entities() {
    return "entities";
  }

  @POST
  @Path("v1/administration/tenants")
  @Produces(MediaType.TEXT_PLAIN)
  @RolesAllowed("administration")
  public String administer() {
    return "administered";
  }

  @GET
  @Path("open/health")
  @Produces(MediaType.TEXT_PLAIN)
  public String health() {
    return "up";
  }
}
