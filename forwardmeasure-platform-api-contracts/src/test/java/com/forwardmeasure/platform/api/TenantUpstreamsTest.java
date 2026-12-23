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
package com.forwardmeasure.platform.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TenantUpstreamsTest {
  private static final String LUX = "did:web:lux.example";
  private static final String JUSTICE = "did:web:justice.example";

  @Test
  void aTenantGetsOnlyItsOwnAddressAndAnUnlistedTenantGetsNone() {
    var upstreams = TenantUpstreams.parse(LUX + "=http://a.lux," + JUSTICE + "=http://a.justice");
    assertEquals(Optional.of("http://a.lux"), upstreams.forTenant(LUX));
    assertEquals(Optional.of("http://a.justice"), upstreams.forTenant(JUSTICE));
    assertEquals(Optional.empty(), upstreams.forTenant("did:web:other.example"));
    assertEquals(Optional.empty(), upstreams.forTenant(null));
    assertTrue(upstreams.configured());
    assertFalse(upstreams.servesEveryTenant());
  }

  @Test
  void oneAddressWithNoTenantServesEveryTenant() {
    var upstreams = TenantUpstreams.parse("http://a.local");
    assertEquals(Optional.of("http://a.local"), upstreams.forTenant(LUX));
    assertEquals(Optional.of("http://a.local"), upstreams.forTenant(null));
    assertTrue(upstreams.servesEveryTenant());
  }

  @Test
  void nothingConfiguredHasNoAddress() {
    for (String blank : new String[] {null, "", "  "}) {
      assertFalse(TenantUpstreams.parse(blank).configured());
      assertEquals(Optional.empty(), TenantUpstreams.parse(blank).forTenant(LUX));
    }
  }

  @Test
  void aMalformedListIsRefused() {
    for (String invalid :
        new String[] {
          "=http://a", LUX + "=", "lux=http://a", LUX + "=http://a," + LUX + "=http://b"
        }) assertThrows(IllegalArgumentException.class, () -> TenantUpstreams.parse(invalid));
  }

  @Test
  void aTokenNamesItsActiveTenant() {
    assertEquals(
        Optional.of(LUX),
        TenantUpstreams.activeTenantDid(
            bearer(
                "{\"organization\":{\"lux\":{\"id\":\"1\",\"forwardmeasure.tenant-did\":[\""
                    + LUX
                    + "\"]}}}")));
  }

  @Test
  void aTokenWithoutExactlyOneTenantNamesNone() {
    for (String claims :
        new String[] {
          "{}",
          "{\"organization\":{}}",
          "{\"organization\":{\"a\":{\"forwardmeasure.tenant-did\":[\"x\"]},"
              + "\"b\":{\"forwardmeasure.tenant-did\":[\"y\"]}}}",
          "{\"organization\":{\"a\":{\"forwardmeasure.tenant-did\":[\"x\",\"y\"]}}}",
          "not json"
        }) assertEquals(Optional.empty(), TenantUpstreams.activeTenantDid(bearer(claims)));
    assertEquals(Optional.empty(), TenantUpstreams.activeTenantDid(null));
    assertEquals(Optional.empty(), TenantUpstreams.activeTenantDid("Basic abc"));
    assertEquals(Optional.empty(), TenantUpstreams.activeTenantDid("Bearer not-a-token"));
  }

  private static String bearer(String claims) {
    var encoder = Base64.getUrlEncoder().withoutPadding();
    return "Bearer e30."
        + encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8))
        + ".signature";
  }

  @Test
  void aTenantIdFindsTheSameAddressAsItsDid() {
    var upstreams =
        TenantUpstreams.parse(
            "did:web:a.example=http://a.example,did:web:b.example=http://b.example");
    var a =
        java.util.UUID.nameUUIDFromBytes(
            "did:web:a.example".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    assertEquals(java.util.Optional.of("http://a.example"), upstreams.forTenantId(a));
    assertEquals(java.util.Optional.empty(), upstreams.forTenantId(java.util.UUID.randomUUID()));
    assertEquals(java.util.Optional.empty(), upstreams.forTenantId(null));
    assertEquals(
        java.util.Optional.of("http://one.example"),
        TenantUpstreams.parse("http://one.example").forTenantId(a));
  }
}
