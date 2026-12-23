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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A dependency failed, or could not be reached, on every attempt {@link DependencyRetry} allows. It
 * names the dependency and how many attempts were made; the last attempt's failure is its cause and
 * every earlier one is suppressed, in order, so nothing any attempt reported is lost. The work that
 * needed the dependency is failed by its owner, by this type, and stays resumable: a person (or the
 * next run) tries it again once the dependency answers.
 */
public final class DependencyUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  private final String dependency;
  private final int attempts;

  DependencyUnavailableException(String dependency, int attempts, List<Exception> failures) {
    super(message(dependency, attempts, failures), failures.getLast());
    this.dependency = dependency;
    this.attempts = attempts;
    for (Exception earlier : failures.subList(0, failures.size() - 1)) addSuppressed(earlier);
  }

  private static String message(String dependency, int attempts, List<Exception> failures) {
    Objects.requireNonNull(dependency, "dependency");
    if (failures.isEmpty()) throw new IllegalArgumentException("no failure to report");
    return dependency
        + " is unavailable: "
        + attempts
        + (attempts == 1 ? " attempt" : " attempts")
        + " failed ("
        + DependencyRetry.ATTEMPTS
        + "); the last: "
        + failures.getLast();
  }

  /** The dependency that did not answer, as the caller named it. */
  public String dependency() {
    return dependency;
  }

  /** How many attempts were made, all of which failed. */
  public int attempts() {
    return attempts;
  }

  /** Every attempt's failure, the first first: the suppressed ones, then the cause. */
  public List<Throwable> failures() {
    List<Throwable> all = new ArrayList<>(List.of(getSuppressed()));
    all.add(getCause());
    return List.copyOf(all);
  }
}
