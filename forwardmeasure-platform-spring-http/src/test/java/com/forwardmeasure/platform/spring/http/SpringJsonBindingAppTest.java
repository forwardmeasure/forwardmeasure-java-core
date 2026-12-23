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
package com.forwardmeasure.platform.spring.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.platform.api.JsonTrees;
import com.forwardmeasure.platform.api.model.JsonDocumentValue;
import com.forwardmeasure.platform.api.testsupport.JsonRequestBindingContract;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import jakarta.ws.rs.ext.ContextResolver;
import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jersey.autoconfigure.ResourceConfigCustomizer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Runs the same Tomcat and Jersey model reader as a Spring service. */
class SpringJsonBindingAppTest extends JsonRequestBindingContract {
  private static ServletWebServerApplicationContext context;

  @BeforeAll
  static void start() {
    context =
        (ServletWebServerApplicationContext)
            new SpringApplicationBuilder(SpringRequestBodyLimitAppTest.Application.class)
                .web(WebApplicationType.SERVLET)
                .properties(
                    "server.port=0",
                    "server.address=127.0.0.1",
                    "test.body.limit=" + RequestBodyLimit.DEFAULT_BYTES)
                .run();
  }

  /** A service can supply its own mapper, as the two OpenWorkflow management services do. */
  public static class ModelResolver implements ContextResolver<ObjectMapper> {
    static final Set<Class<?>> ASKED = ConcurrentHashMap.newKeySet();

    private final ObjectMapper mapper = JsonTrees.mapper();

    @Override
    public ObjectMapper getContext(Class<?> type) {
      ASKED.add(type);
      return mapper;
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class ResolverConfiguration {
    @Bean
    ResourceConfigCustomizer modelResolver() {
      return config -> config.register(ModelResolver.class);
    }
  }

  @Test
  void aServicesOwnMapperKeepsItsSettingsAndAcceptsTheEntireKey() throws Exception {
    try (var app =
        (ServletWebServerApplicationContext)
            new SpringApplicationBuilder(
                    SpringRequestBodyLimitAppTest.Application.class, ResolverConfiguration.class)
                .web(WebApplicationType.SERVLET)
                .properties(
                    "server.port=0",
                    "server.address=127.0.0.1",
                    "test.body.limit=" + RequestBodyLimit.DEFAULT_BYTES)
                .run()) {
      URI endpoint =
          URI.create("http://127.0.0.1:" + app.getWebServer().getPort() + "/v1/bodies/document");
      String key = "property".repeat(10_000);
      JsonDocumentValue document =
          new JsonDocumentValue()
              .valueType(JsonDocumentValue.ValueTypeEnum.JSON)
              .valueJson(
                  com.forwardmeasure.platform.api.ContractJson.values(
                      Map.of(key, com.fasterxml.jackson.databind.node.TextNode.valueOf("value"))));
      var response = post(endpoint, JsonTrees.mapper().writeValueAsBytes(document));
      assertEquals(200, response.statusCode(), response.body());
      assertTrue(
          ModelResolver.ASKED.contains(JsonDocumentValue.class),
          "The service's own mapper must be the one selected for the model");
      assertTrue(key.equals(response.body()), "The selected mapper must preserve the entire key");
    }
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  @Override
  protected URI endpoint() {
    return URI.create("http://127.0.0.1:" + context.getWebServer().getPort() + "/v1/bodies");
  }
}
