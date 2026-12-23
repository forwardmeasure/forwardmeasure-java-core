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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BackoffTest {
  private static final String PREFIX = "SERVICE_WAIT";
  private static final Backoff DEFAULTS =
      new Backoff(Duration.ofMillis(50), Duration.ofSeconds(10), 2, 0.5);

  private static Backoff read(Map<String, String> environment) {
    return Backoff.fromEnvironment(environment::get, PREFIX, DEFAULTS);
  }

  @Test
  void eachWaitGrowsByTheMultiplierUpToTheMaximum() {
    Backoff backoff = DependencyRetry.DEFAULT_BACKOFF;
    List<Duration> waits = new java.util.ArrayList<>();
    for (int failures = 1; failures <= 9; failures++) waits.add(backoff.wait(failures));
    assertEquals(
        List.of(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L, 60L),
        waits.stream().map(Duration::toSeconds).toList());
    assertEquals(Duration.ofMinutes(1), backoff.wait(Integer.MAX_VALUE));
    assertEquals(
        Duration.ofMillis(1500),
        new Backoff(Duration.ofSeconds(1), Duration.ofHours(1), 1.5, 0).wait(2));
    assertEquals(
        Duration.ofDays(1),
        new Backoff(Duration.ofSeconds(1), Duration.ofDays(1), 1e300, 0).wait(3));
    assertThrows(IllegalArgumentException.class, () -> backoff.wait(0));
  }

  @Test
  void aZeroInitialWaitStaysZero() {
    Backoff none = new Backoff(Duration.ZERO, Duration.ofMinutes(1), 1e300, 0.5);
    assertEquals(Duration.ZERO, none.wait(1));
    assertEquals(Duration.ZERO, none.wait(5000));
    assertEquals(Duration.ZERO, none.jittered(7, 0.9));
  }

  @Test
  void jitterShortensAWaitByAtMostItsFraction() {
    Backoff backoff = new Backoff(Duration.ofSeconds(10), Duration.ofMinutes(1), 2, 0.2);
    assertEquals(Duration.ofSeconds(10), backoff.jittered(1, 0));
    assertEquals(Duration.ofSeconds(9), backoff.jittered(1, 0.5));
    assertEquals(Duration.ofSeconds(36), backoff.jittered(3, 0.5));
    Duration shortest = backoff.jittered(1, Math.nextDown(1.0));
    assertTrue(shortest.compareTo(Duration.ofSeconds(8)) >= 0, shortest.toString());
    assertTrue(shortest.compareTo(Duration.ofSeconds(9)) < 0, shortest.toString());
    Backoff exact = new Backoff(Duration.ofSeconds(10), Duration.ofMinutes(1), 2, 0);
    assertEquals(Duration.ofSeconds(20), exact.jittered(2, 0.99));
    for (double outside : new double[] {-0.1, 1, Double.NaN})
      assertThrows(IllegalArgumentException.class, () -> backoff.jittered(1, outside));
  }

  @Test
  void unsetValuesAreTheDefaultsAndSetValuesAreRead() {
    assertEquals(DEFAULTS, read(Map.of()));
    assertEquals(
        new Backoff(Duration.ofSeconds(2), Duration.ofMinutes(5), 3, 0),
        read(
            Map.of(
                PREFIX + Backoff.INITIAL_BACKOFF, " PT2S ",
                PREFIX + Backoff.MAXIMUM_BACKOFF, "PT5M",
                PREFIX + Backoff.MULTIPLIER, "3",
                PREFIX + Backoff.JITTER, "0")));
    assertEquals(
        new Backoff(Duration.ZERO, Duration.ZERO, 1, 1),
        read(
            Map.of(
                PREFIX + Backoff.INITIAL_BACKOFF, "PT0S",
                PREFIX + Backoff.MAXIMUM_BACKOFF, "PT0S",
                PREFIX + Backoff.MULTIPLIER, "1",
                PREFIX + Backoff.JITTER, "1")));
  }

  @Test
  void anUnreadableDurationIsRefusedNamingTheSettingWithItsParseFailure() {
    for (String value : List.of("", "1s", "one second", "P")) {
      RetrySettingRefused refused =
          assertThrows(
              RetrySettingRefused.class,
              () -> read(Map.of(PREFIX + Backoff.MAXIMUM_BACKOFF, value)));
      assertEquals(PREFIX + Backoff.MAXIMUM_BACKOFF, refused.setting());
      assertEquals(value, refused.value());
      assertInstanceOf(DateTimeParseException.class, refused.getCause());
      assertTrue(refused.getMessage().startsWith(PREFIX + "_MAXIMUM_BACKOFF must be"));
    }
  }

  @Test
  void aValueThatBreaksARuleIsRefusedNamingTheSetting() {
    record Case(String suffix, String value) {}
    for (Case refusedCase :
        List.of(
            new Case(Backoff.INITIAL_BACKOFF, "-PT1S"),
            new Case(Backoff.INITIAL_BACKOFF, "PT11S"),
            new Case(Backoff.MAXIMUM_BACKOFF, "-PT1S"),
            new Case(Backoff.MAXIMUM_BACKOFF, "PT0.01S"),
            new Case(Backoff.MULTIPLIER, "0.5"),
            new Case(Backoff.MULTIPLIER, "NaN"),
            new Case(Backoff.MULTIPLIER, "Infinity"),
            new Case(Backoff.MULTIPLIER, "double"),
            new Case(Backoff.MULTIPLIER, ""),
            new Case(Backoff.JITTER, "-0.1"),
            new Case(Backoff.JITTER, "1.5"),
            new Case(Backoff.JITTER, "NaN"))) {
      RetrySettingRefused refused =
          assertThrows(
              RetrySettingRefused.class,
              () -> read(Map.of(PREFIX + refusedCase.suffix(), refusedCase.value())),
              refusedCase.toString());
      String expected =
          refusedCase.value().equals("PT11S") ? Backoff.MAXIMUM_BACKOFF : refusedCase.suffix();
      assertEquals(PREFIX + expected, refused.setting(), refusedCase.toString());
      assertTrue(refused.getMessage().startsWith(PREFIX + expected + " must be "));
    }
  }

  @Test
  void aScheduleBuiltInCodeIsCheckedByItsComponentNames() {
    RetrySettingRefused missing =
        assertThrows(
            RetrySettingRefused.class, () -> new Backoff(null, Duration.ofSeconds(1), 2, 0));
    assertEquals("initial", missing.setting());
    assertNull(missing.value());
    assertTrue(missing.getMessage().endsWith("not nothing"));
    assertEquals(
        "maximum",
        assertThrows(RetrySettingRefused.class, () -> new Backoff(Duration.ZERO, null, 2, 0))
            .setting());
    assertEquals(
        "maximum",
        assertThrows(
                RetrySettingRefused.class,
                () -> new Backoff(Duration.ofSeconds(2), Duration.ofSeconds(1), 2, 0))
            .setting());
    assertEquals(
        "multiplier",
        assertThrows(
                RetrySettingRefused.class, () -> new Backoff(Duration.ZERO, Duration.ZERO, 0.99, 0))
            .setting());
    assertEquals(
        "jitter",
        assertThrows(
                RetrySettingRefused.class, () -> new Backoff(Duration.ZERO, Duration.ZERO, 1, 2))
            .setting());
    Backoff same = new Backoff(Duration.ofSeconds(1), Duration.ofSeconds(1), 1, 0);
    assertSame(same.maximum(), same.wait(3));
  }

  @Test
  void aRequiredScheduleReadsAllFourAndRefusesTheFirstUnsetOneByName() {
    String prefix = "SOME_RELAY_HOLD";
    var all =
        Map.of(
            prefix + Backoff.INITIAL_BACKOFF, "PT0.2S",
            prefix + Backoff.MAXIMUM_BACKOFF, "PT5S",
            prefix + Backoff.MULTIPLIER, "2",
            prefix + Backoff.JITTER, "0.25");
    assertEquals(
        new Backoff(Duration.ofMillis(200), Duration.ofSeconds(5), 2, 0.25),
        Backoff.required(all::get, prefix));
    for (String missing : all.keySet()) {
      var some = new java.util.HashMap<>(all);
      some.remove(missing);
      var refused =
          assertThrows(RetrySettingRefused.class, () -> Backoff.required(some::get, prefix));
      assertEquals(missing, refused.setting());
      assertNull(refused.value());
    }
    var blank = new java.util.HashMap<>(all);
    blank.put(prefix + Backoff.JITTER, " ");
    assertEquals(
        prefix + Backoff.JITTER,
        assertThrows(RetrySettingRefused.class, () -> Backoff.required(blank::get, prefix))
            .setting());
    var broken = new java.util.HashMap<>(all);
    broken.put(prefix + Backoff.MAXIMUM_BACKOFF, "PT0.1S");
    assertEquals(
        prefix + Backoff.MAXIMUM_BACKOFF,
        assertThrows(RetrySettingRefused.class, () -> Backoff.required(broken::get, prefix))
            .setting());
  }
}
