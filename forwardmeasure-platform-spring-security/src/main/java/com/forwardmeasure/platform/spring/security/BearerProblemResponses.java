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
package com.forwardmeasure.platform.spring.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Objects;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.ExceptionHandlingConfigurer;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer;

/**
 * Makes every refusal a bearer-token chain answers by itself the platform's problem: a 401 ({@link
 * ProblemAuthenticationEntryPoint}) for a request with no token where one is needed and for a token
 * that fails validation, and a 403 ({@link ProblemAccessDeniedHandler}) for an authenticated caller
 * the chain doesn't allow. Spring Security's own answers for these have no body.
 *
 * <p>{@link SecurityProblemsAutoConfiguration} adds it to every {@link HttpSecurity} Spring
 * creates, before the service's own configuration, so it runs before the resource server's and the
 * exception handling's set-up and both use these answers. It changes only how a refusal is written,
 * never which requests are refused, and it leaves a chain without {@code oauth2ResourceServer}
 * alone.
 */
public final class BearerProblemResponses
    extends AbstractHttpConfigurer<BearerProblemResponses, HttpSecurity> {
  private final ProblemAuthenticationEntryPoint unauthenticated;
  private final ProblemAccessDeniedHandler denied;

  public BearerProblemResponses(ObjectMapper mapper) {
    Objects.requireNonNull(mapper, "mapper");
    this.unauthenticated = new ProblemAuthenticationEntryPoint(mapper);
    this.denied = new ProblemAccessDeniedHandler(mapper);
  }

  @Override
  @SuppressWarnings("unchecked")
  public void init(HttpSecurity http) {
    OAuth2ResourceServerConfigurer<HttpSecurity> resourceServer =
        http.getConfigurer(OAuth2ResourceServerConfigurer.class);
    if (resourceServer == null) return;
    // A token that fails validation: the resource server's filter answers with this entry point.
    // It also registers both as the exception handling's defaults when it is set up after this.
    resourceServer.authenticationEntryPoint(unauthenticated).accessDeniedHandler(denied);
    // No token where one is needed, or a caller the rules refuse: the exception translation
    // filter answers with these, whatever order the chain's configurers are set up in.
    ExceptionHandlingConfigurer<HttpSecurity> exceptions =
        http.getConfigurer(ExceptionHandlingConfigurer.class);
    if (exceptions != null) {
      exceptions.authenticationEntryPoint(unauthenticated).accessDeniedHandler(denied);
    }
  }
}
