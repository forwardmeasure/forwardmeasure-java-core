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
package com.forwardmeasure.platform.server.jaxrs;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * The one wait of every service, on every framework, for the next piece of a request body: a client
 * that sends nothing for longer than {@value #SETTING} (an ISO-8601 duration, default {@code PT8M})
 * while its body is being read is cut off. It is an idle wait, renewed by every piece that arrives,
 * never a total: a slow upload of any size completes as long as data keeps arriving.
 *
 * <p>Each framework is given the value as its own setting for that wait: Quarkus {@code
 * quarkus.http.read-timeout} (its own default 60 s), Micronaut {@code
 * micronaut.server.idle-timeout} (5 min) and Tomcat's connector {@code connectionTimeout} through
 * Spring's {@code server.tomcat.connection-timeout} (60 s). It applies to every service, including
 * those that stream their request bodies ({@link RequestBodyLimit#STREAMS_DECLARATION}).
 */
public final class BodyIdleTimeout {
  /** The environment variable that sets the wait: an ISO-8601 duration, such as {@code PT8M}. */
  public static final String SETTING = "FORWARDMEASURE_HTTP_BODY_IDLE_TIMEOUT";

  /** The wait when {@link #SETTING} is not set: 8 minutes. */
  public static final Duration DEFAULT = Duration.ofMinutes(8);

  /**
   * The longest wait every framework can be given: Tomcat takes it in milliseconds as an {@code
   * int} (2,147,483,647 ms, about 24.8 days); a longer value would wrap there, so it is refused.
   */
  public static final Duration LONGEST = Duration.ofMillis(Integer.MAX_VALUE);

  private BodyIdleTimeout() {}

  /** The wait this process's environment sets ({@link #configured}). */
  public static Duration fromEnvironment() {
    return configured(System::getenv);
  }

  /**
   * The wait {@code environment} sets: {@link #SETTING}, or {@link #DEFAULT} when it is unset or
   * blank.
   *
   * @throws IllegalStateException when {@link #SETTING} is not an ISO-8601 duration, is not at
   *     least one millisecond (zero, negative, or shorter), or is longer than {@link #LONGEST}
   */
  public static Duration configured(UnaryOperator<String> environment) {
    Objects.requireNonNull(environment, "environment");
    String value = environment.apply(SETTING);
    if (value == null || value.isBlank()) return DEFAULT;
    Duration wait;
    try {
      wait = Duration.parse(value.strip());
    } catch (DateTimeParseException notADuration) {
      throw new IllegalStateException(
          SETTING + " must be an ISO-8601 duration such as PT8M, not '" + value + "'",
          notADuration);
    }
    // Every framework takes the wait in whole milliseconds, and reads 0 as "no wait at all" or
    // "wait forever": a value shorter than a millisecond is refused with the non-positive ones.
    if (wait.compareTo(Duration.ofMillis(1)) < 0) {
      throw new IllegalStateException(
          SETTING + " must be a positive duration of at least one millisecond, not " + value);
    }
    if (wait.compareTo(LONGEST) > 0) {
      throw new IllegalStateException(
          SETTING
              + " must be at most "
              + LONGEST
              + " (Tomcat takes it in milliseconds as an int), not "
              + value);
    }
    return wait;
  }
}
