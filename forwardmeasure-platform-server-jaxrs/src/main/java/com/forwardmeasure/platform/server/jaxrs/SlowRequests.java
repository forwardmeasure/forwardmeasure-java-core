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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs every request a service is still working on after {@link #REPORT_AFTER}, the same on every
 * framework, so a request that is never answered says where it is stuck instead of nothing at all
 * (2026-11-17: a publication's call to definition management went unanswered for ten minutes, and
 * neither side logged a line). Each framework's earliest hook tells it when a request arrives,
 * before authentication, and when its answer ends or its connection closes; the hook that runs on
 * the thread working on the request names that thread.
 *
 * <p>A request still running after {@link #REPORT_AFTER} is logged once at WARN with its method,
 * path, correlation id and time so far, and the stack of the thread working on it. When no thread
 * is known yet (it is still authenticating, or waiting for a worker or a connection) every thread's
 * stack is logged instead, at most once per {@link #DUMP_AT_MOST_EVERY}. A reported request logs
 * again when it ends. It logs nothing else: no query string, body or header but the correlation id,
 * and it changes no request.
 */
public final class SlowRequests {
  /** How long a request runs before it is logged as slow. */
  public static final Duration REPORT_AFTER = Duration.ofSeconds(15);

  /** How often open requests are checked. */
  static final Duration CHECK_EVERY = Duration.ofSeconds(5);

  /** How often, at most, every thread's stack is logged. */
  static final Duration DUMP_AT_MOST_EVERY = Duration.ofMinutes(1);

  /**
   * How long a request is watched at all. A hook that is never told a request ended would otherwise
   * keep it forever.
   */
  static final Duration WATCH_AT_MOST = Duration.ofHours(1);

  /** How many frames of one thread's stack are logged. */
  static final int MAX_FRAMES = 60;

  private static final Logger LOG = LoggerFactory.getLogger(SlowRequests.class);
  private static final SlowRequests SHARED = new SlowRequests(LOG, System::nanoTime, true);

  private final Logger log;
  private final LongSupplier nanoTime;
  private final Supplier<Map<Thread, StackTraceElement[]>> threads;
  private final boolean scheduled;
  private final Map<Long, Request> open = new ConcurrentHashMap<>();
  private final AtomicLong ids = new AtomicLong();
  private volatile ScheduledExecutorService checker;
  private long lastDumpNanos;
  private boolean dumped;

  /** The service's one watchdog, checked by its own daemon thread once a request has arrived. */
  public static SlowRequests shared() {
    return SHARED;
  }

  private SlowRequests(Logger log, LongSupplier nanoTime, boolean scheduled) {
    this(log, nanoTime, Thread::getAllStackTraces, scheduled);
  }

  /** A watchdog nothing schedules: a test calls {@link #check()} with its own clock. */
  SlowRequests(
      Logger log, LongSupplier nanoTime, Supplier<Map<Thread, StackTraceElement[]>> threads) {
    this(log, nanoTime, threads, false);
  }

  private SlowRequests(
      Logger log,
      LongSupplier nanoTime,
      Supplier<Map<Thread, StackTraceElement[]>> threads,
      boolean scheduled) {
    this.log = Objects.requireNonNull(log, "log");
    this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    this.threads = Objects.requireNonNull(threads, "threads");
    this.scheduled = scheduled;
  }

  /**
   * A request has arrived.
   *
   * @param method its HTTP method
   * @param path its path, without the query string
   * @param correlationHeader its raw {@value ProblemLog#CORRELATION_HEADER} header, or null
   */
  public Request arrived(String method, String path, String correlationHeader) {
    if (scheduled && checker == null) start();
    Request request =
        new Request(
            ids.incrementAndGet(),
            String.valueOf(method),
            String.valueOf(path),
            ProblemLog.correlationId(correlationHeader),
            nanoTime.getAsLong());
    open.put(request.id, request);
    return request;
  }

  /** How many requests are being watched: arrived, and neither ended nor given up on. */
  public int open() {
    return open.size();
  }

  private synchronized void start() {
    if (checker != null) return;
    ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(
            work -> {
              Thread thread = new Thread(work, "slow-request-watchdog");
              thread.setDaemon(true);
              return thread;
            });
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            check();
          } catch (RuntimeException failure) {
            LOG.warn("Checking for slow requests failed", failure);
          }
        },
        CHECK_EVERY.toNanos(),
        CHECK_EVERY.toNanos(),
        TimeUnit.NANOSECONDS);
    checker = executor;
  }

  /**
   * Logs each open request newly past {@link #REPORT_AFTER}, and stops watching one past {@link
   * #WATCH_AT_MOST}.
   *
   * @return what was logged, one entry per log line
   */
  synchronized List<String> check() {
    long now = nanoTime.getAsLong();
    List<String> logged = new ArrayList<>();
    List<Request> due =
        open.values().stream()
            .filter(request -> !request.reported && elapsed(request, now) >= REPORT_AFTER.toNanos())
            .sorted(Comparator.comparingLong(request -> request.id))
            .toList();
    boolean anyUnhandled = false;
    for (Request request : due) {
      request.reported = true;
      Thread handler = request.handler;
      String line;
      if (handler != null) {
        line =
            request.describe()
                + " is still running after "
                + seconds(elapsed(request, now))
                + " s on thread "
                + handler.getName()
                + " ("
                + handler.getState()
                + "):"
                + frames(handler.getStackTrace());
      } else {
        anyUnhandled = true;
        line =
            request.describe()
                + " is still running after "
                + seconds(elapsed(request, now))
                + " s and no request thread has taken it yet (it is authenticating, or waiting for"
                + " a worker or a connection)";
      }
      log.warn(line);
      logged.add(line);
    }
    if (anyUnhandled) {
      String dump;
      if (!dumped || now - lastDumpNanos >= DUMP_AT_MOST_EVERY.toNanos()) {
        dumped = true;
        lastDumpNanos = now;
        dump = "Every thread's stack, for the slow requests above:" + allThreads();
      } else {
        dump =
            "Every thread's stack was logged less than "
                + DUMP_AT_MOST_EVERY.toSeconds()
                + " s ago; see that entry";
      }
      log.warn(dump);
      logged.add(dump);
    }
    for (Request request : List.copyOf(open.values())) {
      if (elapsed(request, now) >= WATCH_AT_MOST.toNanos() && open.remove(request.id) != null) {
        String line =
            request.describe()
                + " has not ended after "
                + WATCH_AT_MOST.toMinutes()
                + " minutes and is no longer watched";
        log.warn(line);
        logged.add(line);
      }
    }
    return logged;
  }

  private String allThreads() {
    StringBuilder dump = new StringBuilder();
    threads.get().entrySet().stream()
        .sorted(Comparator.comparing(entry -> entry.getKey().getName()))
        .forEach(
            entry ->
                dump.append("\n\"")
                    .append(entry.getKey().getName())
                    .append("\" ")
                    .append(entry.getKey().getState())
                    .append(frames(entry.getValue())));
    return dump.toString();
  }

  private static String frames(StackTraceElement[] stack) {
    StringBuilder frames = new StringBuilder();
    for (int i = 0; i < stack.length && i < MAX_FRAMES; i++) {
      frames.append("\n\tat ").append(stack[i]);
    }
    if (stack.length > MAX_FRAMES) {
      frames.append("\n\t... ").append(stack.length - MAX_FRAMES).append(" more");
    }
    return frames.toString();
  }

  private static long elapsed(Request request, long now) {
    return now - request.arrivedNanos;
  }

  private static String seconds(long nanos) {
    return String.valueOf(Duration.ofNanos(nanos).toSeconds());
  }

  /** One request being watched. */
  public final class Request {
    private final long id;
    private final String method;
    private final String path;
    private final String correlation;
    private final long arrivedNanos;
    private volatile Thread handler;
    private volatile boolean reported;

    private Request(long id, String method, String path, String correlation, long arrivedNanos) {
      this.id = id;
      this.method = method;
      this.path = path;
      this.correlation = correlation;
      this.arrivedNanos = arrivedNanos;
    }

    /** The thread now working on this request, whose stack is logged if it is slow. */
    public void handledBy(Thread thread) {
      this.handler = thread;
    }

    /**
     * The request's answer ended, or its connection closed: it is no longer watched. One that was
     * logged as slow logs that it ended. Calling it again does nothing.
     *
     * @param status the answer's HTTP status, or 0 when none was sent
     */
    public void ended(int status) {
      if (open.remove(id) == null || !reported) return;
      log.info(
          "{} ended with status {} after {} s",
          describe(),
          status,
          seconds(nanoTime.getAsLong() - arrivedNanos));
    }

    private String describe() {
      return method + " " + path + " (correlation id " + correlation + ")";
    }
  }
}
