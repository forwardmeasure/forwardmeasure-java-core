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

import java.util.Map;
import java.util.Optional;

/**
 * Capacity of each generated Apache client. A platform deployment supplies the complete pair. A
 * standalone SDK with no pool configuration leaves the HTTP library's defaults intact.
 */
public record HttpPoolSettings(int maxTotal, int maxPerRoute) {
  public static final String MANAGED = "FORWARDMEASURE_HTTP_POOL_MANAGED";
  public static final String TOTAL = "FORWARDMEASURE_HTTP_POOL_MAX_TOTAL";
  public static final String PER_ROUTE = "FORWARDMEASURE_HTTP_POOL_MAX_PER_ROUTE";

  public HttpPoolSettings {
    if (maxTotal <= 0 || maxPerRoute <= 0 || maxPerRoute > maxTotal)
      throw new IllegalArgumentException("Require 0 < " + PER_ROUTE + " <= " + TOTAL);
  }

  private static final class Environment {
    static final Optional<HttpPoolSettings> SETTINGS = fromEnvironment(System.getenv());
  }

  /** Framework startup and clients, including standalone jobs, consume the same immutable value. */
  public static Optional<HttpPoolSettings> configured() {
    return Environment.SETTINGS;
  }

  public static Optional<HttpPoolSettings> fromEnvironment(Map<String, String> source) {
    if (source.containsKey(MANAGED) && !"true".equals(source.get(MANAGED)))
      throw new IllegalArgumentException(MANAGED + " must be true when supplied");
    if (!source.containsKey(MANAGED)
        && !source.containsKey(TOTAL)
        && !source.containsKey(PER_ROUTE)) return Optional.empty();
    return Optional.of(new HttpPoolSettings(read(source, TOTAL), read(source, PER_ROUTE)));
  }

  private static int read(Map<String, String> source, String name) {
    String value = source.get(name);
    if (value == null || !value.matches("[1-9][0-9]*"))
      throw new IllegalArgumentException(name + " must be a positive integer");
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException(name + " exceeds the maximum capacity", invalid);
    }
  }
}
