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

import com.forwardmeasure.platform.server.jaxrs.JaxrsProblemMapper;
import io.quarkus.security.UnauthorizedException;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * No authenticated caller where JAX-RS requires one (e.g. {@code @Authenticated}): a 401 problem.
 * The HTTP layer's own 401s are {@link ProblemChallengeMechanism}'s. Ahead of Quarkus REST's own
 * mapper, which is registered at priority {@code Priorities.USER} or later and has an empty body.
 */
@Provider
@Priority(Priorities.USER - 100)
public class UnauthorizedProblemMapper extends JaxrsProblemMapper<UnauthorizedException> {
  private static final Logger LOG = LoggerFactory.getLogger(UnauthorizedProblemMapper.class);

  @Override
  public Response toResponse(UnauthorizedException exception) {
    return answered(LOG, SecurityProblems.unauthorized(), exception);
  }
}
