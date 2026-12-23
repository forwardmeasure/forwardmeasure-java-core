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

import java.util.Arrays;

/**
 * A named rule that turns an identifier's raw value into its normalized value. The entity profile
 * catalogue names one per identifier scheme ({@code format.normalizer}); {@link
 * IdentifierValues#normalize(NormalizationRule, String)} applies it. Each rule only reshapes the
 * value: a scheme's pattern and check decide whether the result is acceptable.
 */
public enum NormalizationRule {
  /** Uppercased, with everything but A-Z and 0-9 removed. Today's default rule. */
  ALPHANUMERIC_UPPER("alphanumeric_upper"),
  /** Trimmed and lowercased; punctuation stays. */
  EMAIL("email"),
  /** Digits only, without an international {@code 00} prefix. */
  PHONE_DIGITS("phone_digits"),
  /**
   * A leading {@code +} and digits. The value must state its country code, with {@code +} or the
   * international {@code 00} prefix; a national number is refused, never guessed.
   */
  E164("e164"),
  /** Digits only, so {@code IMO 9074729} becomes {@code 9074729}. */
  IMO("imo"),
  /** Uppercased alphanumerics. I, O, and Q stay, so the scheme's pattern refuses them. */
  VIN("vin"),
  /** Uppercased alphanumerics. */
  IBAN("iban"),
  /** Uppercased alphanumerics. */
  LEI("lei");

  private final String id;

  NormalizationRule(String id) {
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
  public static NormalizationRule named(String id) {
    return Arrays.stream(values())
        .filter(rule -> rule.id.equals(id))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("No normalization rule is named " + id));
  }
}
