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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OutboundAddressPolicyTest {
  private static InetAddress address(String literal) {
    try {
      return InetAddress.getByName(literal);
    } catch (java.net.UnknownHostException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  /**
   * Every address a connection could use to reach the cluster, the node, the cloud's metadata
   * server or a private network is refused - including IPv4 written inside IPv6.
   */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "127.0.0.1",
        "127.255.255.254",
        "0.0.0.0",
        "0.1.2.3",
        "10.0.0.1",
        "10.255.255.255",
        "172.16.0.1",
        "172.31.255.255",
        "192.168.1.1",
        "169.254.169.254",
        "168.63.129.16",
        "100.64.0.1",
        "100.127.255.254",
        "192.0.0.1",
        "192.0.2.1",
        "198.18.0.1",
        "198.19.255.255",
        "198.51.100.1",
        "203.0.113.1",
        "224.0.0.1",
        "239.255.255.255",
        "240.0.0.1",
        "255.255.255.255",
        "::",
        "::1",
        "fe80::1",
        "fec0::1",
        "fc00::1",
        "fd12:3456::1",
        "ff02::1",
        "::ffff:10.0.0.1",
        "::ffff:169.254.169.254",
        "64:ff9b::a00:1",
        "2002:a00:1::1",
        "2001:db8::1",
        "2001::1",
        "2001:20::1",
        "3fff::1",
        "64:ff9b:1::a00:1",
        "5f00::1",
        "::ffff:0:a00:1"
      })
  void refusesEveryPrivateLocalAndReservedAddress(String literal) {
    assertTrue(OutboundAddressPolicy.publicOnly().refused(address(literal)), literal);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "8.8.8.8",
        "1.1.1.1",
        "151.101.1.140",
        "172.32.0.1",
        "100.128.0.1",
        "2607:f8b0:4004:800::200e",
        "2a04:4e42::81",
        "::ffff:8.8.8.8",
        "64:ff9b::808:808",
        "2002:808:808::1"
      })
  void allowsPublicAddresses(String literal) {
    assertFalse(OutboundAddressPolicy.publicOnly().refused(address(literal)), literal);
  }

  /**
   * An operator can name networks a connection may reach although they are private (an intranet).
   */
  @Test
  void permittedNetworksAreReachableAndNothingElseIs() {
    var policy = OutboundAddressPolicy.permitting(List.of("10.20.0.0/16", "fd00:1::/32"));
    assertFalse(policy.refused(address("10.20.3.4")));
    assertTrue(policy.refused(address("10.21.0.1")));
    assertFalse(policy.refused(address("fd00:1::5")));
    assertTrue(policy.refused(address("fd00:2::5")));
    assertTrue(policy.refused(address("127.0.0.1")));
  }

  @Test
  void aMalformedPermittedNetworkIsRefusedAtStartup() {
    for (String bad : List.of("10.0.0.0", "10.0.0.0/33", "fd00::/129", "not-a-network/8", "/8"))
      assertThrows(
          IllegalArgumentException.class,
          () -> OutboundAddressPolicy.permitting(List.of(bad)),
          bad);
  }

  @Test
  void aNetworkNamesItsOwnPrefix() {
    assertEquals("10.20.0.0/16", OutboundAddressPolicy.Network.parse("10.20.0.0/16").toString());
  }

  /** A cluster may give a service any address, but never this machine's or a metadata server's. */
  @Test
  void aClusterServiceMayBePrivateButNeverThisMachineOrAMetadataServer() {
    var policy = OutboundAddressPolicy.clusterService();
    for (String service :
        List.of("10.96.0.10", "172.20.1.1", "100.64.3.4", "34.118.224.9", "fd12::9"))
      assertFalse(policy.refused(address(service)), service);
    for (String never :
        List.of(
            "127.0.0.1",
            "0.0.0.0",
            "169.254.169.254",
            "100.100.100.200",
            "192.0.0.192",
            "168.63.129.16",
            "224.0.0.1",
            "255.255.255.255",
            "::1",
            "::",
            "fe80::1",
            "ff02::1",
            "fd00:ec2::254",
            "fd20:ce::254",
            "64:ff9b::a9fe:a9fe",
            "2002:7f00:1::1")) assertTrue(policy.refused(address(never)), never);
  }
}
