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
package com.forwardmeasure.platform.micronaut.http;

import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.http.server.HttpServerConfiguration;
import jakarta.inject.Singleton;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Gives Micronaut's body limits the platform's one value ({@link RequestBodyLimit}), so no service
 * sets them: {@code micronaut.server.max-request-size} and {@code max-request-buffer-size} (the
 * largest body Micronaut buffers, as it does to bind JSON; Micronaut's own defaults are 10 MB) and
 * {@code micronaut.server.multipart.max-file-size} (1 MB). Micronaut refuses a body past them,
 * declared or still arriving, with a {@code ContentLengthExceededException}, which {@link
 * MicronautContentLengthExceededProblemHandler} answers with the platform's typed problem. A
 * retired per-service setting, or a value that is not a positive number, stops the service at
 * start. A service whose deployment declares it streams its request bodies ({@link
 * RequestBodyLimit#STREAMS_DECLARATION}) is given no limit ({@link RequestBodyLimit#UNLIMITED}),
 * and the platform setting stops it at start.
 */
@Singleton
public class MicronautRequestBodyLimit
    implements BeanCreatedEventListener<HttpServerConfiguration> {
  private final LongSupplier limit;

  public MicronautRequestBodyLimit() {
    this(RequestBodyLimit::fromEnvironment);
  }

  MicronautRequestBodyLimit(LongSupplier limit) {
    this.limit = Objects.requireNonNull(limit, "limit");
  }

  @Override
  public HttpServerConfiguration onCreated(BeanCreatedEvent<HttpServerConfiguration> event) {
    return apply(event.getBean());
  }

  HttpServerConfiguration apply(HttpServerConfiguration configuration) {
    long bytes = limit.getAsLong();
    configuration.setMaxRequestSize(bytes);
    // The largest body Micronaut holds in one buffer, an int: a streamed body is never buffered, so
    // a service that streams its bodies buffers only its commands.
    configuration.setMaxRequestBufferSize(Math.min(bytes, Integer.MAX_VALUE));
    if (configuration.getMultipart() != null) configuration.getMultipart().setMaxFileSize(bytes);
    return configuration;
  }

  /**
   * The same for the multipart configuration Micronaut creates as a bean of its own, which the
   * server reads apart from its parent.
   */
  @Singleton
  public static class Multipart
      implements BeanCreatedEventListener<HttpServerConfiguration.MultipartConfiguration> {
    private final LongSupplier limit;

    public Multipart() {
      this(RequestBodyLimit::fromEnvironment);
    }

    Multipart(LongSupplier limit) {
      this.limit = Objects.requireNonNull(limit, "limit");
    }

    @Override
    public HttpServerConfiguration.MultipartConfiguration onCreated(
        BeanCreatedEvent<HttpServerConfiguration.MultipartConfiguration> event) {
      HttpServerConfiguration.MultipartConfiguration multipart = event.getBean();
      multipart.setMaxFileSize(limit.getAsLong());
      return multipart;
    }
  }
}
