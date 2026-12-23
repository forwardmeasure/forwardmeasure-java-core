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

import com.forwardmeasure.platform.server.jaxrs.JsonReadLimits;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.ext.Providers;
import jakarta.ws.rs.ext.ReaderInterceptor;
import jakarta.ws.rs.ext.ReaderInterceptorContext;
import java.io.IOException;
import org.glassfish.jersey.jackson.internal.jackson.jaxrs.json.JacksonJsonProvider;
import org.glassfish.jersey.message.MessageProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.jersey.autoconfigure.ResourceConfigCustomizer;
import org.springframework.context.annotation.Bean;

/** Applies the read policy to Jersey's selected JSON reader, including a service's own mapper. */
@AutoConfiguration
@ConditionalOnClass({ResourceConfigCustomizer.class, JacksonJsonProvider.class})
public class JerseyJsonReadConfiguration {
  @Bean
  ResourceConfigCustomizer jerseyJsonReadPolicy() {
    return resources ->
        resources
            .property(MessageProperties.JSON_MAX_STRING_LENGTH, Integer.MAX_VALUE)
            .register(JsonReader.class);
  }

  /**
   * Jersey owns its default mapper and may select a different mapper for each media type and model.
   */
  public static class JsonReader implements ReaderInterceptor {
    @Context Providers providers;

    @Override
    public Object aroundReadFrom(ReaderInterceptorContext context) throws IOException {
      var type = context.getType();
      var mediaType = context.getMediaType();
      var reader =
          providers.getMessageBodyReader(
              type, context.getGenericType(), context.getAnnotations(), mediaType);
      if (reader instanceof JacksonJsonProvider jackson) {
        var mapper = jackson.locateMapper(type, mediaType);
        JsonReadLimits.applyTo(mapper);
        com.forwardmeasure.platform.api.JsonTrees.applyTo(mapper);
      }
      return context.proceed();
    }
  }
}
