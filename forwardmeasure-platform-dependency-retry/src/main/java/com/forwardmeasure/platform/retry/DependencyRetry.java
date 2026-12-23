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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The platform's one setting for a dependency that fails or cannot be reached (a geocoder, a search
 * index, object storage, a peer service that is down, answers 5xx or refuses the connection), and
 * the helper that applies it. A call is tried; a failure its caller's predicate says is temporary
 * (by type) is tried again after the {@link Backoff} wait, up to {@code attempts} attempts in all;
 * after the last, {@link DependencyUnavailableException} names the dependency and keeps every
 * attempt's failure. A permanent failure is thrown at once, as it was raised, with the temporary
 * failures before it suppressed. An interrupted thread makes no further attempt ({@link
 * DependencyRetryInterruptedException}, interrupt status kept). Use it only for a call that is safe
 * to repeat: idempotent, or carrying an idempotency key.
 *
 * <p>The setting, read from the environment alike in every framework and in plain Jobs and workers:
 * {@value #ATTEMPTS} (a whole number of attempts, at least 1; {@value #DEFAULT_ATTEMPTS} when
 * unset), {@value #INITIAL_BACKOFF} ({@code PT1S}), {@value #MAXIMUM_BACKOFF} ({@code PT1M}),
 * {@value #MULTIPLIER} ({@code 2}) and {@value #JITTER} ({@code 0.2}): about four minutes of
 * attempts by default. {@value #CONNECT_TIMEOUT} ({@code PT30S}) bounds opening one connection to
 * the dependency, for the clients that take it ({@link #connectTimeout()}); nothing else of an
 * attempt has a clock. The platform default is these values; a service overrides them by setting
 * the same variables for itself (its release's {@code dependencyRetry} Helm values, or the
 * service's own environment entry). A value that cannot be used is refused when the service starts,
 * naming the setting ({@link RetrySettingRefused}).
 *
 * <p>Waiting on work that is still progressing (a long answer still arriving, another operation's
 * hold, a delivery draining) is not a dependency failure: it has no attempt count, and does not use
 * this setting.
 */
public final class DependencyRetry {

  /** The prefix of the setting's environment variables. */
  public static final String PREFIX = "FORWARDMEASURE_DEPENDENCY_RETRY";

  /** The number of attempts, the first included. */
  public static final String ATTEMPTS = PREFIX + "_ATTEMPTS";

  /** The wait after the first failed attempt. */
  public static final String INITIAL_BACKOFF = PREFIX + Backoff.INITIAL_BACKOFF;

  /** The longest wait between two attempts. */
  public static final String MAXIMUM_BACKOFF = PREFIX + Backoff.MAXIMUM_BACKOFF;

  /** How much each wait grows over the one before. */
  public static final String MULTIPLIER = PREFIX + Backoff.MULTIPLIER;

  /** The fraction of each wait drawn at random. */
  public static final String JITTER = PREFIX + Backoff.JITTER;

  /** The longest wait for one connection to the dependency to open. */
  public static final String CONNECT_TIMEOUT = PREFIX + "_CONNECT_TIMEOUT";

  /** {@value #ATTEMPTS} when unset. */
  public static final int DEFAULT_ATTEMPTS = 10;

  /**
   * The waits when unset: {@code PT1S} doubling to {@code PT1M}, each up to 20 % shorter at random.
   */
  public static final Backoff DEFAULT_BACKOFF =
      new Backoff(Duration.ofSeconds(1), Duration.ofMinutes(1), 2, 0.2);

  /** {@value #CONNECT_TIMEOUT} when unset: 30 seconds. */
  public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(30);

  /** The setting when none of its variables is set. */
  public static final DependencyRetry DEFAULTS =
      new DependencyRetry(
          DEFAULT_ATTEMPTS,
          DEFAULT_BACKOFF,
          DEFAULT_CONNECT_TIMEOUT,
          Thread::sleep,
          DependencyRetry::draw);

  private static final System.Logger LOG = System.getLogger(DependencyRetry.class.getName());

  /** One attempt of the call. */
  @FunctionalInterface
  public interface Attempt<T, E extends Exception> {
    /** Makes the call once. */
    T attempt() throws E;
  }

  /** One attempt of a call that returns nothing. */
  @FunctionalInterface
  public interface Action<E extends Exception> {
    /** Makes the call once. */
    void run() throws E;
  }

  /** Waits between attempts. */
  @FunctionalInterface
  public interface Sleeper {
    /** Waits {@code duration}, or less when interrupted. */
    void sleep(Duration duration) throws InterruptedException;
  }

  private final int attempts;
  private final Backoff backoff;
  private final Duration connectTimeout;
  private final Sleeper sleeper;
  private final DoubleSupplier random;

  private DependencyRetry(
      int attempts,
      Backoff backoff,
      Duration connectTimeout,
      Sleeper sleeper,
      DoubleSupplier random) {
    if (attempts < 1)
      throw new RetrySettingRefused(
          ATTEMPTS, Integer.toString(attempts), "a whole number of at least 1", null);
    if (connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero())
      throw new RetrySettingRefused(
          CONNECT_TIMEOUT,
          connectTimeout == null ? null : connectTimeout.toString(),
          "an ISO-8601 duration longer than zero",
          null);
    this.attempts = attempts;
    this.backoff = Objects.requireNonNull(backoff, "backoff");
    this.connectTimeout = connectTimeout;
    this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    this.random = Objects.requireNonNull(random, "random");
  }

  /**
   * The setting of {@code attempts} attempts with {@code backoff}'s waits, each connection opened
   * within {@code connectTimeout}.
   *
   * @throws RetrySettingRefused when {@code attempts} is below 1 or {@code connectTimeout} is not
   *     longer than zero
   */
  public static DependencyRetry of(int attempts, Backoff backoff, Duration connectTimeout) {
    return new DependencyRetry(
        attempts, backoff, connectTimeout, Thread::sleep, DependencyRetry::draw);
  }

  /**
   * The setting this process's environment gives.
   *
   * @throws RetrySettingRefused naming the variable, when a value cannot be used
   */
  public static DependencyRetry configured() {
    return fromEnvironment(System.getenv());
  }

  /**
   * The setting {@code environment} gives.
   *
   * @throws RetrySettingRefused naming the variable, when a value cannot be used
   */
  public static DependencyRetry fromEnvironment(Map<String, String> environment) {
    Objects.requireNonNull(environment, "environment");
    return fromEnvironment((Function<String, String>) environment::get);
  }

  /**
   * The setting {@code environment} gives, reading each variable through it.
   *
   * @throws RetrySettingRefused naming the variable, when a value cannot be used
   */
  public static DependencyRetry fromEnvironment(Function<String, String> environment) {
    Objects.requireNonNull(environment, "environment");
    int attempts = DEFAULT_ATTEMPTS;
    String value = environment.apply(ATTEMPTS);
    if (value != null) {
      String digits = value.strip();
      if (digits.isEmpty() || !digits.chars().allMatch(c -> c >= '0' && c <= '9'))
        throw new RetrySettingRefused(ATTEMPTS, value, "a whole number of at least 1", null);
      try {
        attempts = Integer.parseInt(digits);
      } catch (NumberFormatException tooLarge) {
        throw new RetrySettingRefused(
            ATTEMPTS, value, "a whole number from 1 to " + Integer.MAX_VALUE, tooLarge);
      }
    }
    Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    String connect = environment.apply(CONNECT_TIMEOUT);
    if (connect != null) {
      try {
        connectTimeout = Duration.parse(connect.strip());
      } catch (java.time.format.DateTimeParseException unreadable) {
        throw new RetrySettingRefused(
            CONNECT_TIMEOUT, connect, "an ISO-8601 duration longer than zero", unreadable);
      }
    }
    return new DependencyRetry(
        attempts,
        Backoff.fromEnvironment(environment, PREFIX, DEFAULT_BACKOFF),
        connectTimeout,
        Thread::sleep,
        DependencyRetry::draw);
  }

  /** The number of attempts, the first included. */
  public int attempts() {
    return attempts;
  }

  /** The waits between attempts. */
  public Backoff backoff() {
    return backoff;
  }

  /** The longest wait for one connection to the dependency to open. */
  public Duration connectTimeout() {
    return connectTimeout;
  }

  /** This setting, waiting through {@code sleeper} instead of {@link Thread#sleep}. */
  public DependencyRetry withSleeper(Sleeper sleeper) {
    return new DependencyRetry(attempts, backoff, connectTimeout, sleeper, random);
  }

  /** This setting, drawing jitter from {@code random} (numbers from 0 up to 1). */
  DependencyRetry withRandom(DoubleSupplier random) {
    return new DependencyRetry(attempts, backoff, connectTimeout, sleeper, random);
  }

  /**
   * {@code attempt}'s answer, trying it again after each failure {@code temporary} accepts, up to
   * {@link #attempts()} attempts.
   *
   * @param dependency the dependency, as failures name it (for example "the geocoder")
   * @param temporary whether a failure may not happen on a later attempt, decided by its type
   * @throws E the first failure {@code temporary} does not accept, as it was raised
   * @throws DependencyUnavailableException when the last attempt failed temporarily
   * @throws DependencyRetryInterruptedException when the thread was interrupted
   */
  public <T, E extends Exception> T call(
      String dependency, Predicate<? super Exception> temporary, Attempt<T, E> attempt) throws E {
    return call(dependency, temporary, failure -> null, attempt);
  }

  /**
   * As {@link #call(String, Predicate, Attempt)}, also waiting at least what the dependency asked
   * for: {@code retryAfter} reads the wait a failure names (an HTTP {@code Retry-After}), or null;
   * no wait is longer than the maximum back-off.
   */
  public <T, E extends Exception> T call(
      String dependency,
      Predicate<? super Exception> temporary,
      Function<? super Exception, Duration> retryAfter,
      Attempt<T, E> attempt)
      throws E {
    Objects.requireNonNull(dependency, "dependency");
    Objects.requireNonNull(temporary, "temporary");
    Objects.requireNonNull(retryAfter, "retryAfter");
    Objects.requireNonNull(attempt, "attempt");
    List<Exception> failures = new ArrayList<>();
    for (int made = 1; ; made++) {
      if (Thread.currentThread().isInterrupted())
        throw new DependencyRetryInterruptedException(
            dependency,
            made - 1,
            new InterruptedException("interrupted before attempt " + made),
            failures);
      Exception failure;
      try {
        return attempt.attempt();
      } catch (Exception failed) {
        failure = failed;
      }
      if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
      if (Thread.currentThread().isInterrupted())
        throw new DependencyRetryInterruptedException(dependency, made, failure, failures);
      if (!temporary.test(failure)) {
        for (Exception earlier : failures) failure.addSuppressed(earlier);
        throw DependencyRetry.<E>rethrown(failure);
      }
      failures.add(failure);
      if (made >= attempts) throw new DependencyUnavailableException(dependency, made, failures);
      Duration wait = wait(made, retryAfter.apply(failure));
      LOG.log(
          System.Logger.Level.WARNING,
          dependency
              + " failed for a temporary reason on attempt "
              + made
              + " of "
              + attempts
              + " ("
              + ATTEMPTS
              + "); trying again in "
              + wait,
          failure);
      try {
        sleeper.sleep(wait);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new DependencyRetryInterruptedException(dependency, made, interrupted, failures);
      }
    }
  }

  /** As {@link #call(String, Predicate, Attempt)}, for a call that returns nothing. */
  public <E extends Exception> void run(
      String dependency, Predicate<? super Exception> temporary, Action<E> action) throws E {
    Objects.requireNonNull(action, "action");
    call(
        dependency,
        temporary,
        () -> {
          action.run();
          return null;
        });
  }

  /** The wait after attempt {@code made} failed: jittered, at least {@code asked}, at most max. */
  private Duration wait(int made, Duration asked) {
    Duration wait = backoff.jittered(made, random.getAsDouble());
    if (asked != null && asked.compareTo(wait) > 0)
      wait = asked.compareTo(backoff.maximum()) > 0 ? backoff.maximum() : asked;
    return wait;
  }

  @SuppressWarnings("unchecked")
  private static <E extends Exception> E rethrown(Exception failure) {
    if (failure instanceof RuntimeException unchecked) throw unchecked;
    return (E) failure;
  }

  private static double draw() {
    return ThreadLocalRandom.current().nextDouble();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof DependencyRetry that
        && attempts == that.attempts
        && backoff.equals(that.backoff)
        && connectTimeout.equals(that.connectTimeout);
  }

  @Override
  public int hashCode() {
    return Objects.hash(attempts, backoff, connectTimeout);
  }

  @Override
  public String toString() {
    return "DependencyRetry[attempts="
        + attempts
        + ", initialBackoff="
        + backoff.initial()
        + ", maximumBackoff="
        + backoff.maximum()
        + ", multiplier="
        + backoff.multiplier()
        + ", jitter="
        + backoff.jitter()
        + ", connectTimeout="
        + connectTimeout
        + "]";
  }
}
