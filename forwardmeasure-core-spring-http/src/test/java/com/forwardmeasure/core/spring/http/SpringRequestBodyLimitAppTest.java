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
package com.forwardmeasure.core.spring.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.core.api.JsonTrees;
import com.forwardmeasure.core.api.model.JsonDocumentValue;
import com.forwardmeasure.core.server.jaxrs.RequestBodyLimit;
import com.forwardmeasure.core.server.jaxrs.RequestProblemsFeature;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.openworkflow.common.model.Violation;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.glassfish.jersey.server.ResourceConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jersey.autoconfigure.JerseyAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * The platform's request-body limit in a Spring service as the services run it: Spring Boot's
 * Tomcat, Spring Boot's Jersey with the platform's problem mappers ({@link
 * RequestProblemsFeature}), the platform's filter with a small limit, and a resource that binds a
 * JSON body. A body past the limit gets the typed problem whether its length is declared or not
 * (the counted stream's failure reaches the problem mapper through Jersey and Jackson).
 */
class SpringRequestBodyLimitAppTest {
  private static final long LIMIT = 300;

  private static final ObjectMapper MAPPER = JsonTrees.mapper();

  private static ConfigurableApplicationContext context;

  private static URI bodies;

  private final HttpClient client =
      HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  /** Binds a generated model from the request body and answers its detail. */
  @Path("/v1/bodies")
  public static class BodiesResource {
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.TEXT_PLAIN)
    public String bind(Problem body) {
      return body.getDetail();
    }

    @POST
    @Path("/document")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.TEXT_PLAIN)
    public String key(JsonDocumentValue document) {
      return document.getValueJson().keySet().iterator().next();
    }
  }

  @SpringBootConfiguration
  @ImportAutoConfiguration({
    TomcatServletWebServerAutoConfiguration.class,
    JerseyAutoConfiguration.class,
    JerseyJsonReadConfiguration.class
  })
  static class Application {
    @Bean
    FilterRegistrationBean<SpringRequestBodyLimitFilter> requestBodyLimitFilter(
        org.springframework.core.env.Environment environment) {
      FilterRegistrationBean<SpringRequestBodyLimitFilter> registration =
          new FilterRegistrationBean<>(
              new SpringRequestBodyLimitFilter(
                  environment.getProperty("test.body.limit", Long.class, LIMIT), MAPPER));
      registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
      registration.addUrlPatterns("/*");
      return registration;
    }

    @Bean
    ResourceConfig resourceConfig() {
      return new ResourceConfig()
          .register(BodiesResource.class)
          .register(RequestProblemsFeature.class);
    }
  }

  @BeforeAll
  static void start() {
    context =
        new SpringApplicationBuilder(Application.class)
            .web(WebApplicationType.SERVLET)
            .properties("server.port=0", "server.address=127.0.0.1")
            .run();
    int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    bodies = URI.create("http://127.0.0.1:" + port + "/v1/bodies");
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  /** A JSON body of a generated model, of about {@code bytes} bytes. */
  private static byte[] body(int bytes) throws Exception {
    return MAPPER.writeValueAsBytes(
        new Problem()
            .type(PlatformProblemType.BAD_REQUEST.getValue())
            .title("Bad")
            .status(400)
            .detail("d".repeat(bytes)));
  }

  private HttpResponse<String> post(byte[] body, boolean declared) throws Exception {
    HttpRequest.BodyPublisher publisher =
        declared
            ? HttpRequest.BodyPublishers.ofByteArray(body)
            // No length known up front: the client sends the body chunked.
            : HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    return client.send(
        HttpRequest.newBuilder(bodies)
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(publisher)
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static void assertTheTypedProblem(HttpResponse<String> response, String declared)
      throws Exception {
    assertEquals(413, response.statusCode(), response.body());
    assertTrue(
        response
            .headers()
            .firstValue("Content-Type")
            .orElseThrow()
            .startsWith("application/problem+json"),
        response.headers().toString());
    Problem problem = MAPPER.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.PAYLOAD_TOO_LARGE.getValue(), problem.getType());
    assertEquals(413, problem.getStatus());
    assertEquals(1, problem.getViolations().size());
    Violation violation = problem.getViolations().getFirst();
    assertEquals("body", violation.getField());
    assertEquals(PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue(), violation.getCode());
    assertTrue(violation.getMessage().contains(RequestBodyLimit.SETTING), violation.getMessage());
    assertTrue(violation.getMessage().contains(Long.toString(LIMIT)), violation.getMessage());
    assertEquals(declared, violation.getRejectedValue());
  }

  @Test
  void aBodyWithinTheLimitIsBoundWhetherItsLengthIsDeclaredOrNot() throws Exception {
    byte[] small = body(10);
    assertTrue(small.length <= LIMIT, small.length + " bytes");
    for (boolean declared : new boolean[] {true, false}) {
      HttpResponse<String> response = post(small, declared);
      assertEquals(200, response.statusCode(), response.body());
      assertEquals("d".repeat(10), response.body());
    }
  }

  @Test
  void aLargerDeclaredBodyGetsTheTypedProblem() throws Exception {
    byte[] large = body(500);
    assertTheTypedProblem(post(large, true), Integer.toString(large.length));
  }

  @Test
  void aLargerChunkedBodyGetsTheTypedProblem() throws Exception {
    assertTheTypedProblem(post(body(500), false), null);
  }

  @Test
  void aMuchLargerChunkedBodyGetsTheTypedProblem() throws Exception {
    assertTheTypedProblem(post(body(64 * 1024), false), null);
  }
}
