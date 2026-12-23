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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ConnectException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DependencyRetryTest {
  private static final Predicate<Exception> CONNECTION = TemporaryFailures::connectionFailure;

  /** Three attempts, no wait: the setting as a test sets it, through its variables. */
  private static final Map<String, String> THREE_QUICK_ATTEMPTS =
      Map.of(
          DependencyRetry.ATTEMPTS, "3",
          DependencyRetry.INITIAL_BACKOFF, "PT0S",
          DependencyRetry.MAXIMUM_BACKOFF, "PT0S");

  private final List<Duration> waits = new ArrayList<>();

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  private DependencyRetry recording(Map<String, String> environment) {
    return DependencyRetry.fromEnvironment(environment).withSleeper(waits::add).withRandom(() -> 0);
  }

  /** A call failing {@code failures} times with a refused connection, then answering. */
  private static DependencyRetry.Attempt<String, IOException> failing(
      int failures, AtomicInteger made) {
    return () -> {
      if (made.incrementAndGet() <= failures)
        throw new ConnectException("refused, attempt " + made.get());
      return "answer";
    };
  }

  @Test
  void unsetTheSettingIsTenAttemptsFromOneSecondDoublingToOneMinute() {
    DependencyRetry unset = DependencyRetry.fromEnvironment(Map.of());
    assertEquals(DependencyRetry.DEFAULTS, unset);
    assertEquals(10, unset.attempts());
    assertEquals(
        new Backoff(Duration.ofSeconds(1), Duration.ofMinutes(1), 2, 0.2), unset.backoff());
    assertEquals(DependencyRetry.DEFAULTS.hashCode(), unset.hashCode());
    assertEquals(
        "DependencyRetry[attempts=10, initialBackoff=PT1S, maximumBackoff=PT1M, multiplier=2.0,"
            + " jitter=0.2, connectTimeout=PT30S]",
        unset.toString());
    assertEquals(Duration.ofSeconds(30), unset.connectTimeout());
    assertEquals(DependencyRetry.fromEnvironment(System.getenv()), DependencyRetry.configured());
    assertEquals("FORWARDMEASURE_DEPENDENCY_RETRY_ATTEMPTS", DependencyRetry.ATTEMPTS);
    assertEquals(
        "FORWARDMEASURE_DEPENDENCY_RETRY_INITIAL_BACKOFF", DependencyRetry.INITIAL_BACKOFF);
    assertEquals(
        "FORWARDMEASURE_DEPENDENCY_RETRY_MAXIMUM_BACKOFF", DependencyRetry.MAXIMUM_BACKOFF);
    assertEquals("FORWARDMEASURE_DEPENDENCY_RETRY_MULTIPLIER", DependencyRetry.MULTIPLIER);
    assertEquals("FORWARDMEASURE_DEPENDENCY_RETRY_JITTER", DependencyRetry.JITTER);
    assertEquals(
        "FORWARDMEASURE_DEPENDENCY_RETRY_CONNECT_TIMEOUT", DependencyRetry.CONNECT_TIMEOUT);
  }

  @Test
  void eachVariableOverridesItsValue() {
    DependencyRetry set =
        DependencyRetry.fromEnvironment(
            Map.of(
                DependencyRetry.ATTEMPTS, " 4 ",
                DependencyRetry.INITIAL_BACKOFF, "PT0.5S",
                DependencyRetry.MAXIMUM_BACKOFF, "PT30S",
                DependencyRetry.MULTIPLIER, "3",
                DependencyRetry.JITTER, "0.1",
                DependencyRetry.CONNECT_TIMEOUT, "PT5S"));
    assertEquals(
        DependencyRetry.of(
            4,
            new Backoff(Duration.ofMillis(500), Duration.ofSeconds(30), 3, 0.1),
            Duration.ofSeconds(5)),
        set);
    assertNotEquals(DependencyRetry.DEFAULTS, set);
    assertNotEquals(DependencyRetry.of(10, set.backoff(), set.connectTimeout()), set);
    assertNotEquals(DependencyRetry.of(4, set.backoff(), Duration.ofSeconds(6)), set);
    assertFalse(set.equals("not a setting"));
    assertEquals(
        1, DependencyRetry.fromEnvironment(Map.of(DependencyRetry.ATTEMPTS, "1")).attempts());
  }

  @Test
  void anAttemptCountThatCannotBeUsedIsRefusedNamingTheSetting() {
    for (String value : List.of("0", "-1", "", " ", "ten", "2.5", "99999999999")) {
      RetrySettingRefused refused =
          assertThrows(
              RetrySettingRefused.class,
              () -> DependencyRetry.fromEnvironment(Map.of(DependencyRetry.ATTEMPTS, value)),
              value);
      assertEquals(DependencyRetry.ATTEMPTS, refused.setting());
      assertEquals(value, refused.value());
      assertTrue(refused.getMessage().startsWith(DependencyRetry.ATTEMPTS + " must be"));
    }
    assertInstanceOf(
        NumberFormatException.class,
        assertThrows(
                RetrySettingRefused.class,
                () ->
                    DependencyRetry.fromEnvironment(
                        Map.of(DependencyRetry.ATTEMPTS, "99999999999")))
            .getCause());
    assertThrows(
        RetrySettingRefused.class,
        () ->
            DependencyRetry.of(
                0, DependencyRetry.DEFAULT_BACKOFF, DependencyRetry.DEFAULT_CONNECT_TIMEOUT));
    for (String value : List.of("PT0S", "-PT1S", "", "30s")) {
      RetrySettingRefused connect =
          assertThrows(
              RetrySettingRefused.class,
              () -> DependencyRetry.fromEnvironment(Map.of(DependencyRetry.CONNECT_TIMEOUT, value)),
              value);
      assertEquals(DependencyRetry.CONNECT_TIMEOUT, connect.setting());
    }
    assertInstanceOf(
        java.time.format.DateTimeParseException.class,
        assertThrows(
                RetrySettingRefused.class,
                () ->
                    DependencyRetry.fromEnvironment(Map.of(DependencyRetry.CONNECT_TIMEOUT, "30s")))
            .getCause());
    assertThrows(
        RetrySettingRefused.class,
        () -> DependencyRetry.of(1, DependencyRetry.DEFAULT_BACKOFF, null));
    RetrySettingRefused backoff =
        assertThrows(
            RetrySettingRefused.class,
            () -> DependencyRetry.fromEnvironment(Map.of(DependencyRetry.MULTIPLIER, "0")));
    assertEquals(DependencyRetry.MULTIPLIER, backoff.setting());
  }

  @Test
  void aCallThatAnswersIsNotRetried() throws IOException {
    AtomicInteger made = new AtomicInteger();
    assertEquals(
        "answer",
        DependencyRetry.DEFAULTS
            .withSleeper(waits::add)
            .call("the geocoder", CONNECTION, failing(0, made)));
    assertEquals(1, made.get());
    assertEquals(List.of(), waits);
  }

  @Test
  void temporaryFailuresAreTriedAgainAfterTheScheduledWaits() throws IOException {
    AtomicInteger made = new AtomicInteger();
    assertEquals("answer", recording(Map.of()).call("the geocoder", CONNECTION, failing(4, made)));
    assertEquals(5, made.get());
    assertEquals(
        List.of(
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(4),
            Duration.ofSeconds(8)),
        waits);
  }

  @Test
  void afterTheLastAttemptTheTypedFailureNamesTheDependencyAndKeepsEveryFailure() {
    AtomicInteger made = new AtomicInteger();
    DependencyUnavailableException unavailable =
        assertThrows(
            DependencyUnavailableException.class,
            () -> recording(THREE_QUICK_ATTEMPTS).call("OpenSearch", CONNECTION, failing(5, made)));
    assertEquals(3, made.get());
    assertEquals("OpenSearch", unavailable.dependency());
    assertEquals(3, unavailable.attempts());
    assertEquals("refused, attempt 3", unavailable.getCause().getMessage());
    assertEquals(
        List.of("refused, attempt 1", "refused, attempt 2"),
        List.of(unavailable.getSuppressed()).stream().map(Throwable::getMessage).toList());
    assertEquals(
        List.of("refused, attempt 1", "refused, attempt 2", "refused, attempt 3"),
        unavailable.failures().stream().map(Throwable::getMessage).toList());
    assertTrue(
        unavailable
            .getMessage()
            .startsWith(
                "OpenSearch is unavailable: 3 attempts failed ("
                    + DependencyRetry.ATTEMPTS
                    + "); the last: java.net.ConnectException: refused, attempt 3"),
        unavailable.getMessage());
    assertEquals(List.of(Duration.ZERO, Duration.ZERO), waits);
  }

  @Test
  void oneAttemptMeansNoRetry() {
    AtomicInteger made = new AtomicInteger();
    DependencyUnavailableException unavailable =
        assertThrows(
            DependencyUnavailableException.class,
            () ->
                recording(Map.of(DependencyRetry.ATTEMPTS, "1"))
                    .call("storage", CONNECTION, failing(1, made)));
    assertEquals(1, made.get());
    assertEquals(1, unavailable.attempts());
    assertTrue(unavailable.getMessage().contains("1 attempt failed"), unavailable.getMessage());
    assertArrayEquals(new Throwable[0], unavailable.getSuppressed());
    assertEquals(List.of(), waits);
  }

  @Test
  void aPermanentFailureIsThrownAtOnceAsRaisedWithTheTemporaryOnesBeforeIt() {
    AtomicInteger made = new AtomicInteger();
    IOException permanent = new IOException("not found");
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                recording(THREE_QUICK_ATTEMPTS)
                    .call(
                        "storage",
                        CONNECTION,
                        () -> {
                          if (made.incrementAndGet() == 1) throw new ConnectException("refused");
                          throw permanent;
                        }));
    assertSame(permanent, thrown);
    assertEquals(2, made.get());
    assertEquals("refused", thrown.getSuppressed()[0].getMessage());
    IllegalStateException unchecked = new IllegalStateException("bug");
    assertSame(
        unchecked,
        assertThrows(
            IllegalStateException.class,
            () ->
                recording(THREE_QUICK_ATTEMPTS)
                    .call(
                        "storage",
                        CONNECTION,
                        () -> {
                          throw unchecked;
                        })));
  }

  @Test
  void aWaitTheDependencyAsksForIsHonouredUpToTheMaximum() throws IOException {
    DependencyRetry retry =
        recording(
            Map.of(
                DependencyRetry.INITIAL_BACKOFF, "PT1S",
                DependencyRetry.MAXIMUM_BACKOFF, "PT10S"));
    List<Duration> asked =
        new ArrayList<>(
            java.util.Arrays.asList(
                Duration.ofSeconds(5), null, Duration.ofHours(1), Duration.ZERO));
    AtomicInteger made = new AtomicInteger();
    assertEquals(
        "answer",
        retry.call("the geocoder", CONNECTION, failure -> asked.remove(0), failing(4, made)));
    assertEquals(
        List.of(
            Duration.ofSeconds(5),
            Duration.ofSeconds(2),
            Duration.ofSeconds(10),
            Duration.ofSeconds(8)),
        waits);
  }

  @Test
  void anInterruptedWaitEndsTheRetriesAndKeepsTheInterrupt() {
    AtomicInteger made = new AtomicInteger();
    DependencyRetryInterruptedException interrupted =
        assertThrows(
            DependencyRetryInterruptedException.class,
            () ->
                DependencyRetry.fromEnvironment(THREE_QUICK_ATTEMPTS)
                    .withSleeper(
                        wait -> {
                          throw new InterruptedException("cancelled");
                        })
                    .call("the launcher", CONNECTION, failing(5, made)));
    assertTrue(Thread.currentThread().isInterrupted());
    assertEquals(1, made.get());
    assertEquals("the launcher", interrupted.dependency());
    assertEquals(1, interrupted.attempts());
    assertInstanceOf(InterruptedException.class, interrupted.getCause());
    assertEquals("refused, attempt 1", interrupted.getSuppressed()[0].getMessage());
    assertEquals("Retrying the launcher was interrupted after 1 attempt", interrupted.getMessage());
  }

  @Test
  void anInterruptedThreadMakesNoAttempt() {
    AtomicInteger made = new AtomicInteger();
    Thread.currentThread().interrupt();
    DependencyRetryInterruptedException interrupted =
        assertThrows(
            DependencyRetryInterruptedException.class,
            () -> recording(Map.of()).call("storage", CONNECTION, failing(0, made)));
    assertEquals(0, made.get());
    assertEquals(0, interrupted.attempts());
    assertTrue(Thread.currentThread().isInterrupted());
    assertTrue(interrupted.getMessage().endsWith("after 0 attempts"));
  }

  @Test
  void anAttemptThatIsInterruptedEndsTheRetries() {
    InterruptedException stop = new InterruptedException("stop");
    DependencyRetryInterruptedException byException =
        assertThrows(
            DependencyRetryInterruptedException.class,
            () ->
                recording(Map.of())
                    .call(
                        "storage",
                        failure -> true,
                        () -> {
                          throw stop;
                        }));
    assertSame(stop, byException.getCause());
    assertArrayEquals(new Throwable[0], byException.getSuppressed());
    assertTrue(Thread.interrupted());

    AtomicInteger made = new AtomicInteger();
    DependencyRetryInterruptedException byFlag =
        assertThrows(
            DependencyRetryInterruptedException.class,
            () ->
                recording(Map.of())
                    .call(
                        "storage",
                        CONNECTION,
                        () -> {
                          if (made.incrementAndGet() == 2) Thread.currentThread().interrupt();
                          throw new ConnectException("refused " + made.get());
                        }));
    assertEquals(2, made.get());
    assertEquals("refused 2", byFlag.getCause().getMessage());
    assertEquals("refused 1", byFlag.getSuppressed()[0].getMessage());
    assertTrue(Thread.currentThread().isInterrupted());
    assertEquals(List.of(Duration.ofSeconds(1)), waits);
  }

  @Test
  void aCallReturningNothingIsRetriedAlike() throws IOException {
    AtomicInteger made = new AtomicInteger();
    recording(THREE_QUICK_ATTEMPTS)
        .run(
            "the decision engine",
            CONNECTION,
            () -> {
              if (made.incrementAndGet() < 3) throw new ConnectException("refused");
            });
    assertEquals(3, made.get());
  }

  @Test
  void theRealWaitIsJitteredWithinTheSchedule() throws IOException {
    DependencyRetry retry =
        DependencyRetry.fromEnvironment(
            Map.of(
                DependencyRetry.ATTEMPTS, "4",
                DependencyRetry.INITIAL_BACKOFF, "PT0.02S",
                DependencyRetry.MAXIMUM_BACKOFF, "PT0.02S",
                DependencyRetry.JITTER, "0.5"));
    List<Duration> drawn = new ArrayList<>();
    DependencyRetry.Sleeper sleep =
        wait -> {
          drawn.add(wait);
          Thread.sleep(wait);
        };
    AtomicInteger made = new AtomicInteger();
    long started = System.nanoTime();
    assertEquals("answer", retry.withSleeper(sleep).call("storage", CONNECTION, failing(3, made)));
    assertTrue(Duration.ofNanos(System.nanoTime() - started).compareTo(Duration.ofMillis(30)) >= 0);
    for (Duration wait : drawn)
      assertTrue(
          wait.compareTo(Duration.ofMillis(10)) >= 0 && wait.compareTo(Duration.ofMillis(20)) <= 0,
          wait.toString());
    AtomicInteger again = new AtomicInteger();
    assertEquals("answer", retry.call("storage", CONNECTION, failing(1, again)));
    assertEquals(2, again.get());
  }
}
