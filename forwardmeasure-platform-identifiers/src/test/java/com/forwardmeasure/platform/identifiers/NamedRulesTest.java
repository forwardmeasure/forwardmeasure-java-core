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
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** The named rules the entity profile catalogue gives each identifier scheme. */
class NamedRulesTest {
  @ParameterizedTest
  @CsvSource({
    "alphanumeric_upper, ab 123-c, AB123C",
    "email, ' Joe.B@X.com ', joe.b@x.com",
    "phone_digits, 0044 20 7946 0958, 442079460958",
    "e164, +44 20 7946 0958, +442079460958",
    "e164, 0044 (20) 7946-0958, +442079460958",
    "e164, '  +1 (202) 555-0143 ', +12025550143",
    "imo, IMO 9074729, 9074729",
    "vin, 1m8gdm9a-xkp042788, 1M8GDM9AXKP042788",
    "iban, gb82 west 1234 5698 7654 32, GB82WEST12345698765432",
    "lei, 5493 001k jtii gc8y 1r12, 5493001KJTIIGC8Y1R12",
  })
  void eachRuleGivesItsNormalizedForm(String rule, String raw, String expected) {
    assertEquals(expected, IdentifierValues.normalize(NormalizationRule.named(rule), raw));
  }

  @Test
  void theKindRulesAreTheNamedRules() {
    for (String raw : new String[] {"ab 123-c", " Joe.B@X.com ", "0044 20 7946", "(020) 7946"}) {
      assertEquals(
          IdentifierValues.normalize("passport", raw),
          IdentifierValues.normalize(NormalizationRule.ALPHANUMERIC_UPPER, raw));
      assertEquals(
          IdentifierValues.normalize("email", raw),
          IdentifierValues.normalize(NormalizationRule.EMAIL, raw));
      assertEquals(
          IdentifierValues.normalize("phone", raw),
          IdentifierValues.normalize(NormalizationRule.PHONE_DIGITS, raw));
    }
  }

  @Test
  void aNationalNumberIsRefusedAndNeverEchoed() {
    var refused =
        assertThrows(
            IdentifierValueRefused.class,
            () -> IdentifierValues.normalize(NormalizationRule.E164, "020 7946 0958"));
    assertFalse(refused.getMessage().contains("7946"));
    assertThrows(
        IdentifierValueRefused.class,
        () -> IdentifierValues.normalize(NormalizationRule.E164, "(202) 555-0143"));
  }

  @ParameterizedTest
  @EnumSource(NormalizationRule.class)
  void nothingLeftIsNoValue(NormalizationRule rule) {
    assertNull(IdentifierValues.normalize(rule, null));
    assertNull(IdentifierValues.normalize(rule, "   "));
    // Email keeps punctuation, since removing it would make different addresses equal.
    if (rule != NormalizationRule.EMAIL) assertNull(IdentifierValues.normalize(rule, " -- "));
  }

  @ParameterizedTest
  @CsvSource({
    "alphanumeric_upper, gb82 west 1234",
    "email, ' Joe.B@X.com '",
    "phone_digits, 0044 20 7946",
    "e164, 0044 20 7946 0958",
    "imo, IMO 9074729",
    "vin, 1m8gdm9a-xkp042788",
    "iban, gb82 west 1234",
    "lei, 5493 001k jtii",
  })
  void normalizingTwiceChangesNothing(String name, String raw) {
    NormalizationRule rule = NormalizationRule.named(name);
    String once = IdentifierValues.normalize(rule, raw);
    assertEquals(once, IdentifierValues.normalize(rule, once));
  }

  @ParameterizedTest
  @CsvSource({
    "imo_mod10, 9074729",
    "imo_mod10, 9321483",
    "vin_mod11, 1M8GDM9AXKP042788",
    "vin_mod11, 11111111111111111",
    "iban_mod97, GB82WEST12345698765432",
    "iban_mod97, DE89370400440532013000",
    "lei_mod97, 5493001KJTIIGC8Y1R12",
    "lei_mod97, 529900T8BM49AURSDO55",
    "luhn, 79927398713",
    "luhn, 4539578763621486",
    "none, ANYTHING",
  })
  void knownGoodValuesPass(String rule, String value) {
    assertTrue(IdentifierValues.passes(CheckRule.named(rule), value));
  }

  @ParameterizedTest
  @CsvSource({
    "imo_mod10, 9074728",
    "imo_mod10, 907472",
    "imo_mod10, 90747A9",
    "vin_mod11, 1M8GDM9A1KP042788",
    "vin_mod11, 1M8GDM9AXKP04278",
    "iban_mod97, GB83WEST12345698765432",
    "iban_mod97, GB82",
    "lei_mod97, 5493001KJTIIGC8Y1R13",
    "luhn, 79927398710",
    "luhn, 7992739871A",
  })
  void knownBadValuesFail(String rule, String value) {
    assertFalse(IdentifierValues.passes(CheckRule.named(rule), value));
  }

  @Test
  void onlyNorthAmericanVinsCarryTheCheckDigit() {
    // World manufacturer identifier W (Germany): position 9 is not a check digit.
    assertTrue(CheckRule.VIN_MOD11.passes("WVWZZZ1JZXW000001"));
    assertFalse(CheckRule.VIN_MOD11.passes("2M8GDM9A1KP042788"));
  }

  @ParameterizedTest
  @EnumSource(CheckRule.class)
  void noValueFailsEveryCheck(CheckRule check) {
    assertFalse(check.passes(null));
    assertFalse(check.passes(""));
  }

  @Test
  void anUnknownRuleNameIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> NormalizationRule.named("soundex"));
    assertThrows(IllegalArgumentException.class, () -> CheckRule.named("mod7"));
  }
}
