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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * Gives every Spring service's bearer-token security chain the platform's 401 and 403 problems
 * ({@link BearerProblemResponses}), as the Quarkus and Micronaut services have them, without each
 * service wiring them. Spring Security applies a {@code Customizer<HttpSecurity>} bean to each
 * {@link HttpSecurity} as it creates it. The problems are written with the application's {@link
 * ObjectMapper}, the one Jersey writes every other problem with; one is created only for a service
 * that has none.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(
    name = {
      "org.springframework.security.config.annotation.web.builders.HttpSecurity",
      "org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter"
    })
public class SecurityProblemsAutoConfiguration {
  @Bean
  public Customizer<HttpSecurity> bearerProblemResponses(ObjectProvider<ObjectMapper> mappers) {
    return http -> http.with(new BearerProblemResponses(mappers.getIfAvailable(ObjectMapper::new)));
  }
}
