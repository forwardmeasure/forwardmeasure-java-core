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
package com.forwardmeasure.core.outbound;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a provider's card may say, refused when it is read and not when a request is sent. */
class OutboundDestinationTest {
  private static final OutboundOrigin REGISTER = OutboundOrigin.parse("https://register.example");

  @Test
  void anOriginIsComparedByItsSchemeNameAndPort() {
    assertEquals(REGISTER, OutboundOrigin.parse("HTTPS://Register.Example:443"));
    assertFalse(REGISTER.equals(OutboundOrigin.parse("https://register.example:8443")));
    assertFalse(REGISTER.equals(OutboundOrigin.parse("http://register.example:443")));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "register.example",
        "ftp://register.example",
        "https://register.example/",
        "https://register.example/path",
        "https://register.example?query",
        "https://user@register.example",
        "https://register.example.",
        "https://10.0.0.1",
        "https://2130706433",
        "https://0x7f000001",
        "https://127.1",
        "https://[::1]",
        "https://register.example:0",
        "https://register.example:70000",
        "https://-register.example",
        "https://regi_ster.example"
      })
  void anythingButASchemeANameAndAPortIsNotAnOrigin(String text) {
    assertThrows(IllegalArgumentException.class, () -> OutboundOrigin.parse(text), text);
  }

  @Test
  void aProviderIsNeverReachedOrRedirectedOverPlainHttp() {
    var plain = OutboundOrigin.parse("http://register.example");
    assertThrows(
        IllegalArgumentException.class,
        () -> OutboundDestination.provider(plain, Set.of(), "test", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> OutboundDestination.provider(REGISTER, Set.of(plain), "test", null));
  }

  @Test
  void aUserAgentCannotAddAHeader() {
    for (String agent : new String[] {"", " ", "test\r\nCookie: a=b", "t\u00e9st"})
      assertThrows(
          IllegalArgumentException.class,
          () -> OutboundDestination.provider(REGISTER, Set.of(), agent, null));
  }

  @Test
  void aKeyCannotTravelInAHeaderThatSteersTheConnection() {
    for (String name : new String[] {"Host", "connection", "Transfer-Encoding", "X Key", "", "X:"})
      assertThrows(
          IllegalArgumentException.class, () -> OutboundCredential.header(name, () -> "k"), name);
  }

  @Test
  void nothingPrintsAKeyOrAnAddress() throws Exception {
    var key = OutboundCredential.header("X-Key", () -> "s3cret");
    var destination = OutboundDestination.provider(REGISTER, Set.of(), "test", key);
    for (Object printed : new Object[] {key, key.read(), destination, REGISTER}) {
      assertFalse(printed.toString().contains("s3cret"), printed.toString());
      assertFalse(printed.toString().contains("register"), printed.toString());
    }
    var unusable =
        assertThrows(
            IllegalArgumentException.class, () -> OutboundOrigin.parse("https://register x"));
    assertFalse(unusable.toString().contains("register"));
    var head =
        new ReplyHead(
            302, java.util.List.of(new ReplyHead.Header("Location", "https://a?sig=x")), true);
    assertFalse(head.toString().contains("sig"));
    assertFalse(head.headers().toString().contains("sig"));
  }

  /** Zero would wait for ever, which is a setting nobody chose. */
  @Test
  void aTimeoutIsAtLeastAMillisecond() {
    var second = Duration.ofSeconds(1);
    for (Duration bad :
        new Duration[] {
          Duration.ZERO, Duration.ofNanos(1), Duration.ofSeconds(-1), Duration.ofDays(30)
        }) {
      assertThrows(IllegalArgumentException.class, () -> new OutboundTimeouts(bad, second));
      assertThrows(IllegalArgumentException.class, () -> new OutboundTimeouts(second, bad));
    }
  }
}
