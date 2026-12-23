/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.platform.identifiers;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

/** A W3C DID Core 1.1 decentralized identifier. */
public record Did(String value) implements Comparable<Did> {
  private static final int MAX_LENGTH = 2_048;

  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public Did {
    Objects.requireNonNull(value, "value");
    if (value.length() > MAX_LENGTH || !conforms(value)) {
      throw new IllegalArgumentException("Identifier must conform to W3C DID Core 1.1 syntax");
    }
  }

  /**
   * Whether {@code value} is {@code did:<method>:<method-specific-id>}: a method of lower-case
   * letters and digits, and an id of colon-separated segments of letters, digits, {@code . _ -} and
   * percent-encoded bytes, whose last segment is not empty. Read in one pass, character by
   * character: a regular expression with a choice inside a repetition recurses once per character
   * and overflowed the stack on a long value.
   */
  private static boolean conforms(String value) {
    if (!value.startsWith("did:")) return false;
    int at = 4;
    while (at < value.length() && isLowerOrDigit(value.charAt(at))) at++;
    if (at == 4 || at >= value.length() || value.charAt(at) != ':') return false;
    at++;
    boolean segmentEmpty = true;
    while (at < value.length()) {
      char c = value.charAt(at);
      if (c == ':') {
        segmentEmpty = true;
        at++;
      } else if (isLowerOrDigit(c) || (c >= 'A' && c <= 'Z') || c == '.' || c == '_' || c == '-') {
        segmentEmpty = false;
        at++;
      } else if (c == '%'
          && at + 2 < value.length()
          && isHex(value.charAt(at + 1))
          && isHex(value.charAt(at + 2))) {
        segmentEmpty = false;
        at += 3;
      } else return false;
    }
    return !segmentEmpty;
  }

  private static boolean isLowerOrDigit(char c) {
    return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
  }

  private static boolean isHex(char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
  }

  public static Did parse(String value) {
    return new Did(value);
  }

  /** {@code null} for a {@code null} or blank value, otherwise the parsed DID. */
  public static Did ofNullable(String value) {
    return value == null || value.isBlank() ? null : parse(value);
  }

  /** The DID's string value, or {@code null} when {@code did} is {@code null}. */
  public static String valueOrNull(Did did) {
    return did == null ? null : did.value();
  }

  public String method() {
    int start = "did:".length();
    return value.substring(start, value.indexOf(':', start));
  }

  public String methodSpecificId() {
    int start = value.indexOf(':', "did:".length()) + 1;
    return value.substring(start);
  }

  @JsonValue
  @Override
  public String toString() {
    return value;
  }

  @Override
  public int compareTo(Did other) {
    return value.compareTo(other.value);
  }
}
