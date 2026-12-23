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

import java.math.BigInteger;
import java.util.Arrays;

/**
 * A named check-digit rule over a normalized identifier value. The entity profile catalogue names
 * one per identifier scheme ({@code format.check}) or per issuer ({@code issuer_formats}). A value
 * of the wrong shape for its rule fails the check.
 */
public enum CheckRule {
  /** No check digit. */
  NONE("none"),
  /** IMO ship number: 7 digits, the last the sum of the first six weighted 7 to 2, mod 10. */
  IMO_MOD10("imo_mod10"),
  /**
   * VIN position 9, mod 11 with weights 8-2, 10, 0, 9-2 (49 CFR 565). Only North American VINs
   * (world manufacturer identifier starting 1-5) must carry it, so other VINs pass unchecked.
   */
  VIN_MOD11("vin_mod11"),
  /** IBAN: the first four characters moved to the end, letters as 10-35, mod 97 is 1. */
  IBAN_MOD97("iban_mod97"),
  /** LEI (ISO 17442): letters as 10-35, mod 97 is 1. */
  LEI_MOD97("lei_mod97"),
  /** Luhn mod 10 over digits. */
  LUHN("luhn");

  private static final int[] VIN_WEIGHTS = {8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2};
  private static final BigInteger NINETY_SEVEN = BigInteger.valueOf(97);

  private final String id;

  CheckRule(String id) {
    this.id = id;
  }

  /** The rule's name as the catalogue writes it. */
  public String id() {
    return id;
  }

  /**
   * The rule the catalogue names.
   *
   * @throws IllegalArgumentException for a name that is no rule
   */
  public static CheckRule named(String id) {
    return Arrays.stream(values())
        .filter(rule -> rule.id.equals(id))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("No check rule is named " + id));
  }

  /** True when the normalized value passes this rule. */
  public boolean passes(String value) {
    if (value == null || value.isEmpty()) return false;
    return switch (this) {
      case NONE -> true;
      case IMO_MOD10 -> imo(value);
      case VIN_MOD11 -> vin(value);
      case IBAN_MOD97 ->
          value.length() > 4
              && alphanumeric(value)
              && mod97(value.substring(4) + value.substring(0, 4));
      case LEI_MOD97 -> alphanumeric(value) && mod97(value);
      case LUHN -> luhn(value);
    };
  }

  private static boolean imo(String value) {
    if (value.length() != 7 || !digits(value)) return false;
    int sum = 0;
    for (int index = 0; index < 6; index++) sum += (value.charAt(index) - '0') * (7 - index);
    return sum % 10 == value.charAt(6) - '0';
  }

  private static boolean vin(String value) {
    if (value.length() != 17 || !alphanumeric(value)) return false;
    char region = value.charAt(0);
    if (region < '1' || region > '5') return true;
    int sum = 0;
    for (int index = 0; index < 17; index++) {
      int transliterated = vinValue(value.charAt(index));
      if (transliterated < 0) return false;
      sum += transliterated * VIN_WEIGHTS[index];
    }
    int remainder = sum % 11;
    return value.charAt(8) == (remainder == 10 ? 'X' : (char) ('0' + remainder));
  }

  private static int vinValue(char character) {
    if (character >= '0' && character <= '9') return character - '0';
    return switch (character) {
      case 'A', 'J' -> 1;
      case 'B', 'K', 'S' -> 2;
      case 'C', 'L', 'T' -> 3;
      case 'D', 'M', 'U' -> 4;
      case 'E', 'N', 'V' -> 5;
      case 'F', 'W' -> 6;
      case 'G', 'P', 'X' -> 7;
      case 'H', 'Y' -> 8;
      case 'R', 'Z' -> 9;
      default -> -1;
    };
  }

  private static boolean mod97(String value) {
    var numeric = new StringBuilder(value.length() * 2);
    for (int index = 0; index < value.length(); index++)
      numeric.append(Character.digit(value.charAt(index), 36));
    return new BigInteger(numeric.toString()).mod(NINETY_SEVEN).intValue() == 1;
  }

  private static boolean luhn(String value) {
    if (!digits(value)) return false;
    int sum = 0;
    for (int index = 0; index < value.length(); index++) {
      int digit = value.charAt(value.length() - 1 - index) - '0';
      if (index % 2 == 1) {
        digit *= 2;
        if (digit > 9) digit -= 9;
      }
      sum += digit;
    }
    return sum % 10 == 0;
  }

  private static boolean digits(String value) {
    return value.chars().allMatch(character -> character >= '0' && character <= '9');
  }

  private static boolean alphanumeric(String value) {
    return value.chars().allMatch(c -> c >= '0' && c <= '9' || c >= 'A' && c <= 'Z');
  }
}
