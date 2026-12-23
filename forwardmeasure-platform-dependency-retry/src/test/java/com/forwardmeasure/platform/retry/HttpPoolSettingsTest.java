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

import static com.forwardmeasure.platform.retry.HttpPoolSettings.MANAGED;
import static com.forwardmeasure.platform.retry.HttpPoolSettings.PER_ROUTE;
import static com.forwardmeasure.platform.retry.HttpPoolSettings.TOTAL;
import static com.forwardmeasure.platform.retry.HttpPoolSettings.fromEnvironment;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HttpPoolSettingsTest {
  @Test
  void unmanagedClientsRetainLibraryDefaultsAndDeploymentsSupplyBothCapacities() {
    assertTrue(fromEnvironment(Map.of()).isEmpty());
    assertEquals(
        new HttpPoolSettings(19, 7),
        fromEnvironment(Map.of(MANAGED, "true", TOTAL, "19", PER_ROUTE, "7")).orElseThrow());
    assertEquals(
        new HttpPoolSettings(1, 1),
        fromEnvironment(Map.of(TOTAL, "1", PER_ROUTE, "1")).orElseThrow());
    for (var settings :
        List.of(
            Map.of(MANAGED, "true"),
            Map.of(MANAGED, ""),
            Map.of(TOTAL, "1"),
            Map.of(PER_ROUTE, "1"),
            Map.of(TOTAL, "1", PER_ROUTE, "2"))) {
      assertThrows(IllegalArgumentException.class, () -> fromEnvironment(settings));
    }
  }

  @Test
  void noCoercionOfInvalidSettings() {
    for (String bad : List.of("", " ", "-1", "0", "1.2", "3e2", "2147483648", " 2")) {
      assertThrows(
          IllegalArgumentException.class,
          () -> fromEnvironment(Map.of(TOTAL, bad, PER_ROUTE, "1")));
      assertThrows(
          IllegalArgumentException.class,
          () -> fromEnvironment(Map.of(TOTAL, "3", PER_ROUTE, bad)));
    }
  }
}
