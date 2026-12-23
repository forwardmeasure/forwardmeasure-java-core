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

import java.util.Locale;
import java.util.Objects;

/**
 * The one rule that turns an identifier's raw value into its normalized value, the value that
 * decides which entity a record joins and what an identifier search finds. Every product calls
 * this. None has a rule of its own.
 *
 * <ul>
 *   <li>Email: trimmed and lowercased. Punctuation stays, since removing it would make different
 *       addresses equal.
 *   <li>Phone: digits only, without an international {@code 00} prefix, so {@code +44 20 7946 0958}
 *       and {@code 0044 20 7946 0958} agree.
 *   <li>Everything else: uppercased, with everything but A-Z and 0-9 removed.
 * </ul>
 *
 * <p>The kind is an identifier's scheme, or its type when it has no scheme. A kind is matched
 * without regard to case. Call {@link #admit} where a value enters the platform, and {@link
 * #normalize} where a value is searched for.
 *
 * <p>The entity profile catalogue names a {@link NormalizationRule} and a {@link CheckRule} per
 * scheme instead; {@link #normalize(NormalizationRule, String)} and {@link #passes} apply them. The
 * three kind rules above are the rules {@link NormalizationRule#EMAIL}, {@link
 * NormalizationRule#PHONE_DIGITS}, and {@link NormalizationRule#ALPHANUMERIC_UPPER}.
 */
public final class IdentifierValues {
  private static final String EMAIL = "email";
  private static final String PHONE = "phone";

  private IdentifierValues() {}

  /** The normalized value, or null when {@code raw} is null or normalizes to nothing. */
  public static String normalize(String kind, String raw) {
    NormalizationRule rule;
    if (EMAIL.equalsIgnoreCase(kind)) rule = NormalizationRule.EMAIL;
    else if (PHONE.equalsIgnoreCase(kind)) rule = NormalizationRule.PHONE_DIGITS;
    else rule = NormalizationRule.ALPHANUMERIC_UPPER;
    return normalize(rule, raw);
  }

  /**
   * The normalized value under a named rule, or null when {@code raw} is null or normalizes to
   * nothing.
   *
   * @throws IdentifierValueRefused when the rule refuses the value ({@link NormalizationRule#E164}
   *     refuses a number without a country code). The message never holds the value.
   */
  public static String normalize(NormalizationRule rule, String raw) {
    Objects.requireNonNull(rule, "rule");
    if (raw == null) return null;
    String normalized =
        switch (rule) {
          case EMAIL -> raw.strip().toLowerCase(Locale.ROOT);
          case PHONE_DIGITS -> {
            String trimmed = raw.strip();
            String digits = keep(trimmed, false);
            yield trimmed.startsWith("00") && digits.startsWith("00")
                ? digits.substring(2)
                : digits;
          }
          case E164 -> e164(raw.strip());
          case IMO -> keep(raw, false);
          case ALPHANUMERIC_UPPER, VIN, IBAN, LEI -> keep(raw.toUpperCase(Locale.ROOT), true);
        };
    return normalized.isEmpty() ? null : normalized;
  }

  /** True when a normalized value passes the named check-digit rule. */
  public static boolean passes(CheckRule check, String normalized) {
    return Objects.requireNonNull(check, "check").passes(normalized);
  }

  private static String e164(String trimmed) {
    String digits = keep(trimmed, false);
    if (digits.isEmpty()) return "";
    if (trimmed.startsWith("+")) return "+" + digits;
    if (trimmed.startsWith("00") && digits.startsWith("00")) return "+" + digits.substring(2);
    throw new IdentifierValueRefused(
        "A phone number must state its country code, with + or 00; a national number is refused");
  }

  /**
   * The normalized value of an identifier entering the platform. A caller may state the normalized
   * value it expects, but never decides it.
   *
   * @param raw the value as its source gave it, which decides the normalized value when present
   * @param supplied the normalized value the caller states, or null or blank for none. Without a
   *     raw value it must already be in normalized form.
   * @return the normalized value, or null when neither value holds anything
   * @throws IdentifierValueRefused when the supplied value is not what the rule gives
   */
  public static String admit(String kind, String raw, String supplied) {
    boolean stated = supplied != null && !supplied.isBlank();
    String normalized = normalize(kind, raw != null ? raw : supplied);
    if (stated && !Objects.equals(normalized, supplied))
      throw new IdentifierValueRefused(
          "A supplied normalized identifier value does not match the normalized form of its value");
    return normalized;
  }

  private static String keep(String value, boolean letters) {
    var kept = new StringBuilder(value.length());
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      if (character >= '0' && character <= '9' || letters && character >= 'A' && character <= 'Z')
        kept.append(character);
    }
    return kept.toString();
  }
}
