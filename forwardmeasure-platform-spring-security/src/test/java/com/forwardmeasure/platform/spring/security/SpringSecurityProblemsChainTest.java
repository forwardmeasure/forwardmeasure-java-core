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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.JsonTrees;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;

/**
 * A service's real Spring Security filter chain, built by Spring from a service's configuration and
 * this module's auto-configurations as Spring Boot finds them, driven with servlet requests in the
 * test process (no server, no container). The service's chain is the one most services write -
 * health open, everything else needs a verified bearer token - and wires none of the platform's
 * answers itself: every refusal Spring Security makes is still the platform's problem, and exactly
 * the same requests are refused.
 */
class SpringSecurityProblemsChainTest {
  private static final String VALID = "valid-token";

  private static final ObjectMapper MAPPER = JsonTrees.mapper();
  private static AnnotationConfigWebApplicationContext context;
  private static Filter security;

  /** The security a service declares: nothing of the platform's in it. */
  @Configuration(proxyBeanMethods = false)
  @EnableWebSecurity
  static class ServiceSecurity {
    @Bean
    ObjectMapper objectMapper() {
      return MAPPER;
    }

    /** Accepts {@link #VALID}; refuses every other token as Spring's JWT decoders do. */
    @Bean
    JwtDecoder jwtDecoder() {
      return token -> {
        if (!VALID.equals(token)) throw new BadJwtException("signature does not verify");
        Instant now = Instant.now();
        return Jwt.withTokenValue(token)
            .header("alg", "RS256")
            .subject("caller")
            .issuedAt(now)
            .expiresAt(now.plusSeconds(300))
            .build();
      };
    }

    @Bean
    SecurityFilterChain serviceSecurity(HttpSecurity http) throws Exception {
      return http.csrf(csrf -> csrf.disable())
          .authorizeHttpRequests(
              requests ->
                  requests
                      .requestMatchers("/actuator/health", "/actuator/health/**")
                      .permitAll()
                      .requestMatchers("/v1/administration/**")
                      .hasAuthority("SCOPE_administration")
                      .anyRequest()
                      .authenticated())
          .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
          .build();
    }
  }

  @BeforeAll
  static void start() throws Exception {
    context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(ServiceSecurity.class);
    // This module's auto-configurations, from the file Spring Boot reads them from.
    for (String candidate :
        ImportCandidates.load(
            AutoConfiguration.class, SpringSecurityProblemsChainTest.class.getClassLoader())) {
      if (candidate.startsWith(SpringSecurityProblemsChainTest.class.getPackageName() + ".")) {
        context.register(Class.forName(candidate));
      }
    }
    context.refresh();
    security = context.getBean("springSecurityFilterChain", Filter.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  @Test
  void aRequestWithoutATokenIsTheAuthenticationRequiredProblem() throws Exception {
    Answer answer = send(request("GET", "/v1/entities", null));

    assertFalse(answer.reachedTheService());
    assertUnauthorized(answer.response());
  }

  @Test
  void aTokenThatFailsValidationIsTheAuthenticationRequiredProblem() throws Exception {
    Answer answer = send(request("GET", "/v1/entities", "not-a-valid-token"));

    assertFalse(answer.reachedTheService());
    assertUnauthorized(answer.response());
  }

  @Test
  void aTokenThatFailsValidationIsRefusedOnAnOpenPathAsBefore() throws Exception {
    Answer answer = send(request("GET", "/actuator/health", "not-a-valid-token"));

    assertFalse(answer.reachedTheService());
    assertUnauthorized(answer.response());
  }

  @Test
  void aCallerTheRulesRefuseIsTheAccessDeniedProblem() throws Exception {
    Answer answer = send(request("POST", "/v1/administration/tenants", VALID));

    assertFalse(answer.reachedTheService());
    MockHttpServletResponse response = answer.response();
    assertEquals(403, response.getStatus());
    assertEquals("application/problem+json", response.getContentType());
    Problem problem = problem(response);
    assertEquals(PlatformProblemType.ACCESS_DENIED.getValue(), problem.getType());
    assertEquals(403, problem.getStatus());
    assertNull(response.getHeader("WWW-Authenticate"));
  }

  @Test
  void theSameRequestsAsBeforeReachTheService() throws Exception {
    assertTrue(send(request("GET", "/v1/entities", VALID)).reachedTheService());
    assertTrue(send(request("GET", "/actuator/health", null)).reachedTheService());
    assertTrue(send(request("GET", "/actuator/health/readiness", null)).reachedTheService());
  }

  private static void assertUnauthorized(MockHttpServletResponse response) throws Exception {
    assertEquals(401, response.getStatus());
    assertEquals("application/problem+json", response.getContentType());
    Problem problem = problem(response);
    assertEquals(PlatformProblemType.AUTHENTICATION_REQUIRED.getValue(), problem.getType());
    assertEquals(401, problem.getStatus());
    // The challenge Quarkus and Micronaut send, without the token's validation details.
    assertEquals("Bearer", response.getHeader("WWW-Authenticate"));
  }

  private static Problem problem(MockHttpServletResponse response) throws Exception {
    return MAPPER.readValue(response.getContentAsByteArray(), Problem.class);
  }

  private static MockHttpServletRequest request(String method, String path, String token) {
    MockHttpServletRequest request = new MockHttpServletRequest(method, path);
    request.setServletPath(path);
    if (token != null) request.addHeader("Authorization", "Bearer " + token);
    return request;
  }

  private static Answer send(MockHttpServletRequest request) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicBoolean reached = new AtomicBoolean();
    security.doFilter(
        request,
        response,
        (served, answer) -> {
          reached.set(true);
          ((HttpServletResponse) answer).setStatus(200);
        });
    return new Answer(response, reached.get());
  }

  private record Answer(MockHttpServletResponse response, boolean reachedTheService) {}
}
