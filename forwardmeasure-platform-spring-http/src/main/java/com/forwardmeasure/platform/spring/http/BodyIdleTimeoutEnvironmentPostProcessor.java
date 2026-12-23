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

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Gives Tomcat the platform's one wait for the next piece of a request body ({@link
 * BodyIdleTimeout}), so no service sets it: {@value #TOMCAT_CONNECTION_TIMEOUT}, which Spring Boot
 * gives the connector as its {@code connectionTimeout} (Tomcat's own default 60 s). While a request
 * body is read, Tomcat's socket read timeout is that value (its upload timeout is off by default,
 * {@code disableUploadTimeout}), and each blocking read of the body waits at most so long for data
 * before it fails with a {@code SocketTimeoutException}; every read starts the wait again, so it
 * never ends an upload that keeps sending. Tomcat's keep-alive timeout, when not set, is the same
 * value. A value that is not a positive ISO-8601 duration stops the service at start.
 *
 * <p>The value is the last of the environment's sources, below a service's application.yaml, which
 * a service should not use for this. It reads the setting from the process environment as Spring
 * presents it ({@link ConfigurableEnvironment#getSystemEnvironment()}).
 */
public class BodyIdleTimeoutEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {
  /** Spring Boot's setting for the Tomcat connector's {@code connectionTimeout}. */
  static final String TOMCAT_CONNECTION_TIMEOUT = "server.tomcat.connection-timeout";

  /** The name of the source this adds. */
  static final String SOURCE = "forwardmeasure-body-idle-timeout";

  @Override
  public void postProcessEnvironment(
      ConfigurableEnvironment environment, SpringApplication application) {
    com.forwardmeasure.platform.retry.HttpPoolSettings.configured();
    Map<String, Object> system = environment.getSystemEnvironment();
    Duration wait =
        BodyIdleTimeout.configured(
            name -> {
              Object value = system.get(name);
              return value == null ? null : value.toString();
            });
    environment
        .getPropertySources()
        .addLast(new MapPropertySource(SOURCE, Map.of(TOMCAT_CONNECTION_TIMEOUT, wait.toString())));
  }

  /** After Spring Boot has read the application's own configuration. */
  @Override
  public int getOrder() {
    return Ordered.LOWEST_PRECEDENCE;
  }
}
