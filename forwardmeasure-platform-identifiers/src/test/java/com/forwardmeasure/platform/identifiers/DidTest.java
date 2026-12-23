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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class DidTest {

  @Test
  void parsesMethodAndMethodSpecificId() {
    Did did = Did.parse("did:web:lux.kriyagentic.com");

    assertEquals("web", did.method());
    assertEquals("lux.kriyagentic.com", did.methodSpecificId());
    assertEquals("did:web:lux.kriyagentic.com", did.toString());
  }

  @Test
  void parsesAMultiSegmentMethodSpecificId() {
    Did did = Did.parse("did:forwardmeasure:tenant:c0d34a2f-387e-4c89-9b84-75c5bbff9a61");

    assertEquals("forwardmeasure", did.method());
    assertEquals("tenant:c0d34a2f-387e-4c89-9b84-75c5bbff9a61", did.methodSpecificId());
  }

  @Test
  void rejectsTextThatDoesNotConformToDidSyntax() {
    assertThrows(IllegalArgumentException.class, () -> new Did("not-a-did"));
    assertThrows(IllegalArgumentException.class, () -> new Did("did:"));
    assertThrows(IllegalArgumentException.class, () -> new Did("did:web:"));
    assertThrows(IllegalArgumentException.class, () -> new Did("DID:web:example.com"));
  }

  @Test
  void aLongValueIsCheckedWithoutExhaustingTheStack() {
    // The longest value allowed, 2,048 characters, accepted; the same value with one character no
    // DID has at its end, refused. The pattern this check replaces recursed once per character
    // and threw StackOverflowError here.
    String longest = "did:web:" + "a%41:".repeat(408);
    assertEquals(2_048, longest.length());
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class, () -> Did.parse(longest), "it ends with an empty segment");
    String accepted = longest.substring(0, 2_047) + "z";
    assertEquals(accepted, Did.parse(accepted).value());
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class, () -> Did.parse(longest.substring(0, 2_047) + "!"));
  }

  @Test
  void aValueOfTenThousandCharactersIsRefusedForItsLengthNotByAnError() {
    // Longer than the 2,048 characters a DID may have: refused, whether its syntax is right
    // (segments of letters and percent-encoded bytes) or wrong (a character no DID has).
    String wellFormed = "did:web:" + "a%41:".repeat(2_000) + "z";
    assertEquals(10_009, wellFormed.length());
    assertThrows(IllegalArgumentException.class, () -> Did.parse(wellFormed));
    assertThrows(IllegalArgumentException.class, () -> Did.parse("did:web:" + "a!".repeat(5_000)));
    assertThrows(IllegalArgumentException.class, () -> Did.parse("x".repeat(10_000)));
  }

  @Test
  void theOnePassCheckAgreesWithTheSyntaxItReplaces() {
    var syntax =
        java.util.regex.Pattern.compile(
            "^did:([a-z0-9]+):"
                + "(?:(?:[A-Za-z0-9._-]|%[0-9A-Fa-f]{2})*:)*"
                + "(?:[A-Za-z0-9._-]|%[0-9A-Fa-f]{2})+$");
    for (String value :
        java.util.List.of(
            "did:web:example.com",
            "did:web:example.com:user:alice",
            "did:key:z6Mk%2Fx",
            "did:a1:::x",
            "did:web:",
            "did:web:a:",
            "did::a",
            "did:Web:a",
            "did:web:a%2",
            "did:web:a%zz",
            "did:web:a%2F",
            "did:web:%2F",
            "DID:web:a",
            "did:web:a b",
            "did:web:a\n",
            "did:web",
            "did:",
            "",
            "did:web:a/b",
            "did:web:a#frag",
            "did:w-b:a",
            "did:web:._-")) {
      boolean accepted;
      try {
        Did.parse(value);
        accepted = true;
      } catch (IllegalArgumentException refused) {
        accepted = false;
      }
      assertEquals(syntax.matcher(value).matches(), accepted, value);
    }
  }
}
