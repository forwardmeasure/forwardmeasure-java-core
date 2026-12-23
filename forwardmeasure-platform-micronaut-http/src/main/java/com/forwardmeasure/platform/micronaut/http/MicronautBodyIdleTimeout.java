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

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.http.server.HttpServerConfiguration;
import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Gives Micronaut the platform's one wait for the next piece of a request body ({@link
 * BodyIdleTimeout}), so no service sets it: {@code micronaut.server.idle-timeout} (Micronaut's own
 * default 5 minutes). It is the one Micronaut setting that cuts off a paused body: the Netty server
 * closes a connection on which nothing was read or written for so long (an {@code IdleStateHandler}
 * all-idle event, in both its HTTP/1.1 and HTTP/2 handlers); every chunk that arrives starts the
 * wait again, so it never ends an upload that keeps sending. Its read and write idle timeouts raise
 * events the server does not act on, and {@code micronaut.server.read-timeout} is not read by the
 * Netty server (Micronaut 5.2, checked in its bytecode). The same close would end an answer the
 * server works on for longer than the wait; {@link MicronautPendingAnswerGuard} keeps it to the
 * times the server waits for the client. A value that is not a positive ISO-8601 duration stops the
 * service at start.
 */
@Singleton
public class MicronautBodyIdleTimeout implements BeanCreatedEventListener<HttpServerConfiguration> {
  private final Supplier<Duration> wait;

  public MicronautBodyIdleTimeout() {
    this(BodyIdleTimeout::fromEnvironment);
    com.forwardmeasure.platform.retry.HttpPoolSettings.configured();
  }

  MicronautBodyIdleTimeout(Supplier<Duration> wait) {
    this.wait = Objects.requireNonNull(wait, "wait");
  }

  @Override
  public HttpServerConfiguration onCreated(BeanCreatedEvent<HttpServerConfiguration> event) {
    return apply(event.getBean());
  }

  HttpServerConfiguration apply(HttpServerConfiguration configuration) {
    configuration.setIdleTimeout(wait.get());
    return configuration;
  }
}
