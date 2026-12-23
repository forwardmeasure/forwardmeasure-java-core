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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BodyIdleTimeoutTest {

  private static Duration configured(String value) {
    return BodyIdleTimeout.configured(Map.of(BodyIdleTimeout.SETTING, value)::get);
  }

  @Test
  void theDefaultIsEightMinutes() {
    assertEquals("PT8M", BodyIdleTimeout.DEFAULT.toString());
    assertEquals(Duration.ofMinutes(8), BodyIdleTimeout.configured(Map.<String, String>of()::get));
    assertEquals(Duration.ofMinutes(8), configured(" "));
  }

  @Test
  void theSettingIsAnIsoDuration() {
    assertEquals(Duration.ofSeconds(3), configured("PT3S"));
    assertEquals(Duration.ofMinutes(45), configured(" pt45m "));
    assertEquals(BodyIdleTimeout.LONGEST, configured("PT" + Integer.MAX_VALUE / 1000 + ".647S"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT0S", "-PT1S", "PT-8M", "PT0.0001S"})
  void aNonPositiveWaitStopsTheServiceAtStartNamingTheSetting(String value) {
    IllegalStateException refused =
        assertThrows(IllegalStateException.class, () -> configured(value));
    assertTrue(refused.getMessage().contains(BodyIdleTimeout.SETTING), refused.getMessage());
  }

  @ParameterizedTest
  @ValueSource(strings = {"8", "8m", "eight minutes", "P"})
  void anUnparseableWaitStopsTheServiceAtStartNamingTheSetting(String value) {
    IllegalStateException refused =
        assertThrows(IllegalStateException.class, () -> configured(value));
    assertTrue(refused.getMessage().contains(BodyIdleTimeout.SETTING), refused.getMessage());
    assertInstanceOf(DateTimeParseException.class, refused.getCause());
  }

  @Test
  void aWaitNoFrameworkCanBeGivenStopsTheServiceAtStart() {
    assertThrows(IllegalStateException.class, () -> configured("PT2147483.648S"));
    assertThrows(IllegalStateException.class, () -> configured("PT99999999999999H"));
  }
}
