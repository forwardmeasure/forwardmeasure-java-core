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
import java.util.Objects;
import java.util.function.Function;

/**
 * A back-off schedule: the wait after the first failure is {@code initial}, each later wait is the
 * one before times {@code multiplier}, and no wait is longer than {@code maximum}. With {@code
 * jitter} j, each wait is drawn evenly from (1 - j) times the scheduled wait up to the scheduled
 * wait, so retries of many callers spread out and no wait exceeds {@code maximum}.
 *
 * <p>Every retry and wait in the platform reads its back-off values through {@link
 * #fromEnvironment}, so no back-off value is written in code except as the documented default of
 * its setting: {@code <PREFIX>_INITIAL_BACKOFF} and {@code <PREFIX>_MAXIMUM_BACKOFF} (ISO-8601
 * durations, zero or longer, the maximum at least the initial), {@code <PREFIX>_MULTIPLIER} (a
 * number, at least 1) and {@code <PREFIX>_JITTER} (a fraction from 0 to 1). {@link DependencyRetry}
 * is the one schedule for a dependency that fails or cannot be reached; a wait on work that is
 * still progressing (no attempt count) names its own prefix.
 *
 * @param initial the wait after the first failure
 * @param maximum the longest wait
 * @param multiplier how much each wait grows over the one before
 * @param jitter the fraction of each wait that is drawn at random
 */
public record Backoff(Duration initial, Duration maximum, double multiplier, double jitter) {

  /** The suffix of the setting for the wait after the first failure. */
  public static final String INITIAL_BACKOFF = "_INITIAL_BACKOFF";

  /** The suffix of the setting for the longest wait. */
  public static final String MAXIMUM_BACKOFF = "_MAXIMUM_BACKOFF";

  /** The suffix of the setting for how much each wait grows. */
  public static final String MULTIPLIER = "_MULTIPLIER";

  /** The suffix of the setting for the fraction of each wait drawn at random. */
  public static final String JITTER = "_JITTER";

  private static final double NANOS_PER_SECOND = 1_000_000_000d;

  /**
   * A schedule of these values.
   *
   * @throws RetrySettingRefused when a duration is missing or negative, the maximum is shorter than
   *     the initial wait, the multiplier is below 1 or not finite, or the jitter is outside 0 to 1
   */
  public Backoff {
    check(initial, maximum, multiplier, jitter, "");
  }

  /**
   * The schedule {@code environment} sets under {@code prefix}, each value it does not set taken
   * from {@code defaults}.
   *
   * @throws RetrySettingRefused naming the setting, when a value set is unreadable or breaks a rule
   */
  public static Backoff fromEnvironment(
      Function<String, String> environment, String prefix, Backoff defaults) {
    Objects.requireNonNull(environment, "environment");
    Objects.requireNonNull(prefix, "prefix");
    Objects.requireNonNull(defaults, "defaults");
    Duration initial = duration(environment, prefix + INITIAL_BACKOFF, defaults.initial());
    Duration maximum = duration(environment, prefix + MAXIMUM_BACKOFF, defaults.maximum());
    double multiplier = number(environment, prefix + MULTIPLIER, defaults.multiplier());
    double jitter = number(environment, prefix + JITTER, defaults.jitter());
    check(initial, maximum, multiplier, jitter, prefix);
    return new Backoff(initial, maximum, multiplier, jitter);
  }

  /**
   * The schedule {@code environment} sets under {@code prefix}, for settings the deployment always
   * supplies: every one of the four is required.
   *
   * @throws RetrySettingRefused naming the setting, when one is unset, unreadable or breaks a rule
   */
  public static Backoff required(Function<String, String> environment, String prefix) {
    Objects.requireNonNull(environment, "environment");
    Objects.requireNonNull(prefix, "prefix");
    Duration initial =
        duration(environment, requireSet(environment, prefix + INITIAL_BACKOFF), null);
    Duration maximum =
        duration(environment, requireSet(environment, prefix + MAXIMUM_BACKOFF), null);
    double multiplier = number(environment, requireSet(environment, prefix + MULTIPLIER), 0);
    double jitter = number(environment, requireSet(environment, prefix + JITTER), 0);
    check(initial, maximum, multiplier, jitter, prefix);
    return new Backoff(initial, maximum, multiplier, jitter);
  }

  /** {@code setting}, refused when {@code environment} leaves it unset or blank. */
  private static String requireSet(Function<String, String> environment, String setting) {
    String value = environment.apply(setting);
    if (value == null || value.isBlank())
      throw new RetrySettingRefused(setting, value, "set", null);
    return setting;
  }

  /**
   * The scheduled wait after {@code failures} failures in a row, before jitter: {@code initial}
   * times {@code multiplier} to the power {@code failures - 1}, at most {@code maximum}.
   *
   * @throws IllegalArgumentException when {@code failures} is below 1
   */
  public Duration wait(int failures) {
    if (failures < 1) throw new IllegalArgumentException("failures must be at least 1");
    if (initial.isZero()) return Duration.ZERO;
    double grown = seconds(initial) * Math.pow(multiplier, failures - 1d);
    return grown >= seconds(maximum) ? maximum : fromSeconds(grown);
  }

  /**
   * The wait after {@code failures} failures in a row, jittered by {@code random}, a number from 0
   * (inclusive) to 1 (exclusive): the scheduled wait less {@code jitter} times {@code random} of
   * it.
   *
   * @throws IllegalArgumentException when {@code failures} is below 1 or {@code random} is outside
   *     0 to 1
   */
  public Duration jittered(int failures, double random) {
    if (!(random >= 0 && random < 1))
      throw new IllegalArgumentException("random must be from 0 up to 1, not " + random);
    Duration scheduled = wait(failures);
    if (jitter == 0 || random == 0) return scheduled;
    return fromSeconds(seconds(scheduled) * (1 - jitter * random));
  }

  private static void check(
      Duration initial, Duration maximum, double multiplier, double jitter, String prefix) {
    String initialName = name(prefix, INITIAL_BACKOFF, "initial");
    String maximumName = name(prefix, MAXIMUM_BACKOFF, "maximum");
    if (initial == null || initial.isNegative())
      throw new RetrySettingRefused(
          initialName, text(initial), "an ISO-8601 duration of zero or longer", null);
    if (maximum == null || maximum.isNegative())
      throw new RetrySettingRefused(
          maximumName, text(maximum), "an ISO-8601 duration of zero or longer", null);
    if (maximum.compareTo(initial) < 0)
      throw new RetrySettingRefused(
          maximumName, maximum.toString(), "at least " + initialName + " (" + initial + ")", null);
    if (!(multiplier >= 1) || Double.isInfinite(multiplier))
      throw new RetrySettingRefused(
          name(prefix, MULTIPLIER, "multiplier"),
          Double.toString(multiplier),
          "a finite number of at least 1",
          null);
    if (!(jitter >= 0 && jitter <= 1))
      throw new RetrySettingRefused(
          name(prefix, JITTER, "jitter"), Double.toString(jitter), "a fraction from 0 to 1", null);
  }

  /** The setting's name under {@code prefix}; the component's name for a schedule built in code. */
  private static String name(String prefix, String suffix, String component) {
    return prefix.isEmpty() ? component : prefix + suffix;
  }

  private static Duration duration(
      Function<String, String> environment, String setting, Duration fallback) {
    String value = environment.apply(setting);
    if (value == null) return fallback;
    try {
      return Duration.parse(value.strip());
    } catch (java.time.format.DateTimeParseException unreadable) {
      throw new RetrySettingRefused(
          setting, value, "an ISO-8601 duration of zero or longer, such as PT1S", unreadable);
    }
  }

  private static double number(
      Function<String, String> environment, String setting, double fallback) {
    String value = environment.apply(setting);
    if (value == null) return fallback;
    try {
      return Double.parseDouble(value.strip());
    } catch (NumberFormatException unreadable) {
      throw new RetrySettingRefused(setting, value, "a number", unreadable);
    }
  }

  private static String text(Duration duration) {
    return duration == null ? null : duration.toString();
  }

  private static double seconds(Duration duration) {
    return duration.getSeconds() + duration.getNano() / NANOS_PER_SECOND;
  }

  private static Duration fromSeconds(double seconds) {
    long whole = (long) Math.floor(seconds);
    long nanos = Math.round((seconds - whole) * NANOS_PER_SECOND);
    return Duration.ofSeconds(whole, nanos);
  }
}
