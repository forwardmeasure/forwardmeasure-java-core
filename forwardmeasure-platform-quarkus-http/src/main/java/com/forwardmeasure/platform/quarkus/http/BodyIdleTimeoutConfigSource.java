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
package com.forwardmeasure.platform.quarkus.http;

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * Gives Quarkus the platform's one wait for the next piece of a request body ({@link
 * BodyIdleTimeout}), so no service sets it: {@value #QUARKUS_READ_TIMEOUT}, the longest a blocking
 * read of the body (Quarkus REST's {@code VertxInputStream}) waits for the next chunk before it
 * fails with "Read timed out" and closes the connection (Quarkus's own default 60 s). The wait
 * starts again with every chunk, so it never ends an upload that keeps sending.
 *
 * <p>The connection's own idle timeout, {@value #QUARKUS_IDLE_TIMEOUT} (Quarkus's default {@link
 * #QUARKUS_IDLE_DEFAULT 30 minutes}), would close a paused connection first if the platform's wait
 * were longer, so it is given the longer of the two: unchanged at 30 minutes for the default.
 *
 * <p>Its ordinal is below a service's application.yaml and the environment, which a service should
 * not use for this; a value that is not a positive ISO-8601 duration stops the service at start.
 */
public class BodyIdleTimeoutConfigSource implements ConfigSource {
  /** Below application.yaml (255), application.properties (250) and the environment (300). */
  static final int ORDINAL = 100;

  /** Quarkus's wait for the next chunk of a body a blocking method reads. */
  static final String QUARKUS_READ_TIMEOUT = "quarkus.http.read-timeout";

  /** Quarkus's (Vert.x's) idle timeout of a connection: nothing read or written for so long. */
  static final String QUARKUS_IDLE_TIMEOUT = "quarkus.http.idle-timeout";

  /** Quarkus's own {@value #QUARKUS_IDLE_TIMEOUT}, which is never lowered. */
  static final Duration QUARKUS_IDLE_DEFAULT = Duration.ofMinutes(30);

  private static final Set<String> NAMES = Set.of(QUARKUS_READ_TIMEOUT, QUARKUS_IDLE_TIMEOUT);

  private final UnaryOperator<String> environment;

  public BodyIdleTimeoutConfigSource() {
    this(System::getenv);
    com.forwardmeasure.platform.retry.HttpPoolSettings.configured();
  }

  BodyIdleTimeoutConfigSource(UnaryOperator<String> environment) {
    this.environment = Objects.requireNonNull(environment, "environment");
  }

  @Override
  public Set<String> getPropertyNames() {
    return NAMES;
  }

  @Override
  public Map<String, String> getProperties() {
    return Map.of(
        QUARKUS_READ_TIMEOUT,
        getValue(QUARKUS_READ_TIMEOUT),
        QUARKUS_IDLE_TIMEOUT,
        getValue(QUARKUS_IDLE_TIMEOUT));
  }

  @Override
  public String getValue(String propertyName) {
    if (!NAMES.contains(propertyName)) return null;
    Duration wait = BodyIdleTimeout.configured(environment);
    if (QUARKUS_IDLE_TIMEOUT.equals(propertyName)) {
      return (wait.compareTo(QUARKUS_IDLE_DEFAULT) > 0 ? wait : QUARKUS_IDLE_DEFAULT).toString();
    }
    return wait.toString();
  }

  @Override
  public int getOrdinal() {
    return ORDINAL;
  }

  @Override
  public String getName() {
    return "forwardmeasure-body-idle-timeout";
  }
}
