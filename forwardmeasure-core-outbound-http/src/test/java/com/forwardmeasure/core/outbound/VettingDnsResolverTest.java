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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VettingDnsResolverTest {
  private static VettingDnsResolver answering(String... literals) throws UnknownHostException {
    InetAddress[] addresses = new InetAddress[literals.length];
    for (int i = 0; i < literals.length; i++) addresses[i] = InetAddress.getByName(literals[i]);
    return new VettingDnsResolver(
        OutboundAddressPolicy.publicOnly(), new FixedNames(Map.of("register.example", addresses)));
  }

  /** A name with one good address and one private one could connect to either. */
  @Test
  void onePrivateAddressRefusesTheWholeName() throws Exception {
    var refused =
        assertThrows(
            RefusedAddressException.class,
            () -> answering("8.8.8.8", "10.0.0.7").resolve("register.example", 443));
    assertEquals("10.0.0.7", refused.address().getHostAddress());
    assertFalse(refused.getMessage().contains("10.0.0.7"));
    assertFalse(refused.getMessage().contains("register"));
  }

  @Test
  void returnsExactlyTheAddressesItChecked() throws Exception {
    var addresses = answering("8.8.8.8", "1.1.1.1").resolve("register.example", 8443);
    assertArrayEquals(
        new String[] {"8.8.8.8", "1.1.1.1"},
        addresses.stream().map(a -> a.getAddress().getHostAddress()).toArray());
    assertEquals(8443, addresses.get(0).getPort());
  }

  /** The library treats "no answer" as permission to resolve again, without the check. */
  @Test
  void aNameWithoutAddressesIsUnknown() {
    assertThrows(UnknownHostException.class, () -> answering().resolve("register.example", 443));
    assertThrows(
        UnknownHostException.class,
        () ->
            new VettingDnsResolver(
                    OutboundAddressPolicy.publicOnly(),
                    new FixedNames(Map.of()) {
                      @Override
                      public InetAddress[] resolve(String host) {
                        return null;
                      }
                    })
                .resolve("register.example", 443));
  }
}
