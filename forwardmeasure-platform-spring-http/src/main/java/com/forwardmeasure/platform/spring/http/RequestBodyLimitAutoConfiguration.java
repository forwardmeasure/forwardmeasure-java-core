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

import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * Puts {@link SpringRequestBodyLimitFilter} first in every Spring service's servlet filter chain,
 * so each enforces the platform's one request-body limit ({@link RequestBodyLimit}) as the Quarkus
 * and Micronaut services do, without each service wiring it. A retired per-service setting, or a
 * value that is not a positive number, stops the service at start.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class RequestBodyLimitAutoConfiguration {
  @Bean
  public FilterRegistrationBean<SpringRequestBodyLimitFilter> requestBodyLimitFilter() {
    FilterRegistrationBean<SpringRequestBodyLimitFilter> registration =
        new FilterRegistrationBean<>(new SpringRequestBodyLimitFilter());
    registration.setName("requestBodyLimitFilter");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    registration.addUrlPatterns("/*");
    registration.setAsyncSupported(true);
    return registration;
  }
}
