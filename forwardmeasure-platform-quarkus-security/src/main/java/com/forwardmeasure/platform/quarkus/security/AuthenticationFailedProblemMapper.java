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
import io.quarkus.security.AuthenticationFailedException;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A bearer token that fails validation: a 401 problem, the same as no token at all. Quarkus REST
 * hands an HTTP-layer AuthenticationFailedException to a custom mapper for it when one exists, so
 * this answers the same as {@link ProblemChallengeMechanism} would. Ahead of Quarkus REST's own
 * mapper, which is registered at priority {@code Priorities.USER} or later and has an empty body.
 */
@Provider
@Priority(Priorities.USER - 100)
public class AuthenticationFailedProblemMapper
    extends JaxrsProblemMapper<AuthenticationFailedException> {
  private static final Logger LOG =
      LoggerFactory.getLogger(AuthenticationFailedProblemMapper.class);

  @Override
  public Response toResponse(AuthenticationFailedException exception) {
    return answered(LOG, SecurityProblems.unauthorized(), exception);
  }
}
