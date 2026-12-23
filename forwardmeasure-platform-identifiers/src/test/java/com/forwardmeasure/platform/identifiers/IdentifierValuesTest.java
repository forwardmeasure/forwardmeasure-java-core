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
package com.forwardmeasure.platform.identifiers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IdentifierValuesTest {
  @ParameterizedTest
  @CsvSource({
    "passport, ab 123-c, AB123C",
    "PASSPORT, ab 123-c, AB123C",
    "lei, 5493 00abc, 549300ABC",
    "iban, GB29-NWBK, GB29NWBK",
    "us_ein, 12-3456789, 123456789",
    ", abc-1, ABC1",
    "email, ' Joe.B@X.com ', joe.b@x.com",
    "EMAIL, Joe.B@X.com, joe.b@x.com",
    "phone, 0044 20 7946, 44207946",
    "phone, +44 20 7946, 44207946",
    "PHONE, (020) 7946, 0207946",
    "passport, 123 456 789, 123456789",
    "passport, ab-123.456/7, AB1234567",
    "national_id, AB 12 34 56 C, AB123456C",
    "company_registration, SC 123 456, SC123456",
    "lei, 5493 001K JTII GC8Y 1R12, 5493001KJTIIGC8Y1R12",
    "iban, GB82 WEST 1234 5698 7654 32, GB82WEST12345698765432",
    "swift_bic, deut de ff, DEUTDEFF",
    "email, ' John.Doe@Example.COM ', john.doe@example.com",
    "phone, +44 20 7946 0958, 442079460958",
    "phone, 0044 (20) 7946-0958, 442079460958",
    "phone, 020 7946 0958, 02079460958",
  })
  void everyProductGetsTheSameValue(String kind, String raw, String expected) {
    assertEquals(expected, IdentifierValues.normalize(kind, raw));
  }

  @Test
  void aValueWithNothingLeftHasNoNormalizedForm() {
    assertNull(IdentifierValues.normalize("passport", null));
    assertNull(IdentifierValues.normalize("passport", " -- "));
    assertNull(IdentifierValues.normalize("phone", "n/a"));
    assertNull(IdentifierValues.normalize("email", "  "));
  }

  @Test
  void normalizingTwiceChangesNothing() {
    for (String kind : new String[] {"passport", "email", "phone", null})
      for (String raw : new String[] {"ab 123-c", "Joe.B@X.com", "0044 20 7946"}) {
        String once = IdentifierValues.normalize(kind, raw);
        assertEquals(once, IdentifierValues.normalize(kind, once));
      }
  }

  @Test
  void admittingWithoutAStatedValueDerivesIt() {
    assertEquals("AB123C", IdentifierValues.admit("passport", "ab 123-c", null));
    assertEquals("AB123C", IdentifierValues.admit("passport", "ab 123-c", " "));
  }

  @Test
  void admittingTheRightStatedValueKeepsIt() {
    assertEquals("AB123C", IdentifierValues.admit("passport", "ab 123-c", "AB123C"));
    assertEquals("AB123C", IdentifierValues.admit("passport", null, "AB123C"));
  }

  @Test
  void aStatedValueThatDisagreesIsRefusedAndNeverEchoed() {
    var refused =
        assertThrows(
            IdentifierValueRefused.class,
            () -> IdentifierValues.admit("passport", "ab 123-c", "SOMEONE-ELSE"));
    assertFalse(refused.getMessage().contains("SOMEONE-ELSE"));
    assertFalse(refused.getMessage().toUpperCase(java.util.Locale.ROOT).contains("AB123C"));
    assertThrows(
        IdentifierValueRefused.class, () -> IdentifierValues.admit("passport", null, "ab 123-c"));
    assertThrows(
        IdentifierValueRefused.class, () -> IdentifierValues.admit("email", "a@x.com", "A@X.COM"));
  }

  @Test
  void admittingNothingGivesNothing() {
    assertNull(IdentifierValues.admit("passport", null, null));
    assertNull(IdentifierValues.admit("passport", " - ", null));
  }
}
