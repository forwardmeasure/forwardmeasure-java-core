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
package com.forwardmeasure.platform.retry;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.function.Function;

/**
 * Reads a single-attempt or connect timeout from the environment: the longest one attempt of a call
 * to a dependency may take before it counts as failed (and, where the call is safe to repeat, is
 * retried with {@link DependencyRetry}). Every such timeout is a setting with an environment
 * variable and a documented default; this reads it alike everywhere, refusing a value that cannot
 * be used with {@link RetrySettingRefused} naming the variable.
 */
public final class TimeoutSetting {
  private TimeoutSetting() {}

  /**
   * The timeout {@code environment} sets as {@code variable}, an ISO-8601 duration longer than
   * zero; {@code fallback} when unset.
   *
   * @throws RetrySettingRefused naming {@code variable}, when its value is unreadable or not longer
   *     than zero
   */
  public static Duration read(
      Function<String, String> environment, String variable, Duration fallback) {
    Objects.requireNonNull(environment, "environment");
    Objects.requireNonNull(variable, "variable");
    Objects.requireNonNull(fallback, "fallback");
    String value = environment.apply(variable);
    if (value == null) return fallback;
    return parse(variable, value);
  }

  /**
   * The timeout {@code environment} sets as {@code variable}, an ISO-8601 duration longer than
   * zero, for a setting the deployment always supplies: there is no fallback.
   *
   * @throws RetrySettingRefused naming {@code variable}, when it is unset, blank, unreadable or not
   *     longer than zero
   */
  public static Duration required(Function<String, String> environment, String variable) {
    Objects.requireNonNull(environment, "environment");
    Objects.requireNonNull(variable, "variable");
    String value = environment.apply(variable);
    if (value == null || value.isBlank())
      throw new RetrySettingRefused(
          variable, value, "set: an ISO-8601 duration longer than zero, such as PT30S", null);
    return parse(variable, value);
  }

  private static Duration parse(String variable, String value) {
    Duration timeout;
    try {
      timeout = Duration.parse(value.strip());
    } catch (DateTimeParseException unreadable) {
      throw new RetrySettingRefused(
          variable, value, "an ISO-8601 duration longer than zero, such as PT30S", unreadable);
    }
    if (timeout.isZero() || timeout.isNegative())
      throw new RetrySettingRefused(variable, value, "an ISO-8601 duration longer than zero", null);
    return timeout;
  }
}
