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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TimeoutSettingTest {
  private static final String VARIABLE = "SOME_SERVICE_CALL_TIMEOUT";

  @Test
  void anUnsetTimeoutIsItsDocumentedDefaultAndASetOneIsRead() {
    assertEquals(
        Duration.ofSeconds(30),
        TimeoutSetting.read(Map.<String, String>of()::get, VARIABLE, Duration.ofSeconds(30)));
    assertEquals(
        Duration.ofMillis(1500),
        TimeoutSetting.read(Map.of(VARIABLE, " PT1.5S ")::get, VARIABLE, Duration.ofSeconds(30)));
  }

  @Test
  void aTimeoutThatCannotBeUsedIsRefusedNamingItsVariable() {
    for (String value : new String[] {"thirty seconds", "PT0S", "-PT1S"}) {
      var refused =
          assertThrows(
              RetrySettingRefused.class,
              () ->
                  TimeoutSetting.read(
                      Map.of(VARIABLE, value)::get, VARIABLE, Duration.ofSeconds(1)));
      assertEquals(VARIABLE, refused.setting());
      assertEquals(value, refused.value());
    }
  }

  @Test
  void aRequiredTimeoutIsReadAndRefusedWhenUnsetBlankOrUnusable() {
    assertEquals(
        Duration.ofMillis(1500),
        TimeoutSetting.required(Map.of(VARIABLE, " PT1.5S ")::get, VARIABLE));
    var unset =
        assertThrows(
            RetrySettingRefused.class,
            () -> TimeoutSetting.required(Map.<String, String>of()::get, VARIABLE));
    assertEquals(VARIABLE, unset.setting());
    assertEquals(null, unset.value());
    for (String value : new String[] {" ", "thirty seconds", "PT0S", "-PT1S"}) {
      var refused =
          assertThrows(
              RetrySettingRefused.class,
              () -> TimeoutSetting.required(Map.of(VARIABLE, value)::get, VARIABLE));
      assertEquals(VARIABLE, refused.setting());
      assertEquals(value, refused.value());
    }
  }
}
