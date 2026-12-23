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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** A request still running after the limit is logged once, with where it is stuck. */
class SlowRequestsTest {
  private static final String CORRELATION = UUID.randomUUID().toString();
  private static final StackTraceElement WAITING =
      new StackTraceElement("com.example.Pool", "borrow", "Pool.java", 42);

  private final AtomicLong now = new AtomicLong();
  private final Thread stuck = new Thread(() -> {}, "executor-thread-7");
  private final SlowRequests watchdog =
      new SlowRequests(
          LoggerFactory.getLogger(SlowRequestsTest.class),
          now::get,
          () -> Map.of(stuck, new StackTraceElement[] {WAITING}));

  private void advance(Duration duration) {
    now.addAndGet(duration.toNanos());
  }

  @Test
  void aRequestAnsweredInTimeIsNeverLogged() {
    SlowRequests.Request request = watchdog.arrived("GET", "/v1/workflows", CORRELATION);
    advance(SlowRequests.REPORT_AFTER.minusSeconds(1));

    assertEquals(List.of(), watchdog.check());
    request.ended(200);
    assertEquals(0, watchdog.open());
    advance(SlowRequests.REPORT_AFTER);
    assertEquals(List.of(), watchdog.check());
  }

  @Test
  void aSlowRequestOnAKnownThreadIsLoggedOnceWithThatThreadsStack() {
    SlowRequests.Request request = watchdog.arrived("GET", "/v1/workflows", CORRELATION);
    request.handledBy(Thread.currentThread());
    advance(SlowRequests.REPORT_AFTER);

    List<String> logged = watchdog.check();

    assertEquals(1, logged.size(), logged::toString);
    String line = logged.getFirst();
    assertTrue(
        line.startsWith(
            "GET /v1/workflows (correlation id "
                + CORRELATION
                + ") is still running after 15 s on thread "
                + Thread.currentThread().getName()),
        line);
    assertTrue(line.contains("\tat "), line);
    // Logged once, however long it then runs.
    advance(SlowRequests.REPORT_AFTER);
    assertEquals(List.of(), watchdog.check());
    request.ended(200);
    assertEquals(0, watchdog.open());
  }

  @Test
  void aSlowRequestNoThreadHasTakenLogsEveryThreadsStackAtMostOncePerMinute() {
    watchdog.arrived("POST", "/v1/workflows", null);
    advance(SlowRequests.REPORT_AFTER);

    List<String> logged = watchdog.check();

    assertEquals(2, logged.size(), logged::toString);
    assertTrue(
        logged
            .getFirst()
            .startsWith(
                "POST /v1/workflows (correlation id none) is still running after 15 s and no"
                    + " request thread has taken it yet"),
        logged.getFirst());
    assertTrue(logged.get(1).contains("\"executor-thread-7\""), logged.get(1));
    assertTrue(logged.get(1).contains("com.example.Pool.borrow(Pool.java:42)"), logged.get(1));

    // Another one soon after points to that dump instead of repeating it.
    watchdog.arrived("GET", "/v1/workflows", null);
    advance(SlowRequests.REPORT_AFTER);
    List<String> soon = watchdog.check();
    assertEquals(2, soon.size(), soon::toString);
    assertTrue(soon.get(1).startsWith("Every thread's stack was logged less than"), soon.get(1));

    // A minute after the dump, the next slow request gets a new one.
    watchdog.arrived("GET", "/v1/workflows", null);
    advance(SlowRequests.DUMP_AT_MOST_EVERY);
    List<String> later = watchdog.check();
    assertTrue(later.getLast().contains("\"executor-thread-7\""), later.getLast());
  }

  @Test
  void anInvalidCorrelationHeaderIsNeverLoggedAsGiven() {
    watchdog.arrived("GET", "/v1/workflows", "forged\nWARN line");
    advance(SlowRequests.REPORT_AFTER);

    String line = watchdog.check().getFirst();

    assertTrue(line.contains("(correlation id invalid)"), line);
    assertFalse(line.contains("forged"), line);
  }

  @Test
  void aRequestNeverEndedIsDroppedAfterTheWatchLimit() {
    watchdog.arrived("GET", "/v1/workflows", CORRELATION);
    advance(SlowRequests.WATCH_AT_MOST);

    List<String> logged = watchdog.check();

    assertEquals(0, watchdog.open());
    assertTrue(
        logged.getLast().endsWith("has not ended after 60 minutes and is no longer watched"),
        logged.getLast());
  }

  @Test
  void endingTwiceIsHarmless() {
    SlowRequests.Request request = watchdog.arrived("GET", "/v1/workflows", CORRELATION);
    request.ended(200);
    request.ended(0);
    assertEquals(0, watchdog.open());
  }
}
