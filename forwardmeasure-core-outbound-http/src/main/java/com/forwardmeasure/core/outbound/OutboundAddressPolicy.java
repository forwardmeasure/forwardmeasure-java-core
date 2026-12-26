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

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Which addresses an outbound connection may use. For a destination outside the platform, public
 * ones only, so that no name or link can make the platform read the cluster, the node, the cloud's
 * metadata server or a private network. An operator may name private networks that are reachable,
 * and nothing else.
 *
 * <p>Refused: loopback, unspecified, link-local, site-local, multicast, private (RFC 1918, IPv6
 * unique-local), shared address space (RFC 6598), benchmarking, documentation and reserved ranges,
 * the broadcast address, and every IPv6 address outside global unicast. IPv4 written inside IPv6
 * (mapped, NAT64, 6to4) is judged as the IPv4 address it carries; Teredo, whose embedded address is
 * obscured, is refused.
 */
public final class OutboundAddressPolicy {
  private static final List<Network> REFUSED_IPV4 =
      List.of(
          Network.parse("0.0.0.0/8"),
          Network.parse("10.0.0.0/8"),
          Network.parse("100.64.0.0/10"),
          Network.parse("127.0.0.0/8"),
          Network.parse("169.254.0.0/16"),
          Network.parse("168.63.129.16/32"),
          Network.parse("172.16.0.0/12"),
          Network.parse("192.0.0.0/24"),
          Network.parse("192.0.2.0/24"),
          Network.parse("192.88.99.0/24"),
          Network.parse("192.168.0.0/16"),
          Network.parse("198.18.0.0/15"),
          Network.parse("198.51.100.0/24"),
          Network.parse("203.0.113.0/24"),
          Network.parse("224.0.0.0/4"),
          Network.parse("240.0.0.0/4"));

  private static final List<Network> REFUSED_IPV6 =
      List.of(
          Network.parse("::/128"),
          Network.parse("::1/128"),
          Network.parse("100::/64"),
          Network.parse("2001::/23"),
          Network.parse("2001:db8::/32"),
          Network.parse("3fff::/20"),
          Network.parse("fc00::/7"),
          Network.parse("fe80::/10"),
          Network.parse("fec0::/10"),
          Network.parse("ff00::/8"));

  /** Never an ordinary service, inside the cluster or out: this machine, or a metadata server. */
  private static final List<Network> NEVER_A_SERVICE =
      List.of(
          Network.parse("0.0.0.0/8"),
          Network.parse("127.0.0.0/8"),
          Network.parse("100.100.100.200/32"),
          Network.parse("168.63.129.16/32"),
          Network.parse("169.254.0.0/16"),
          Network.parse("192.0.0.192/32"),
          Network.parse("224.0.0.0/4"),
          Network.parse("255.255.255.255/32"),
          Network.parse("::/128"),
          Network.parse("::1/128"),
          Network.parse("fd00:ec2::254/128"),
          Network.parse("fd20:ce::254/128"),
          Network.parse("fe80::/10"),
          Network.parse("ff00::/8"));

  private static final Network GLOBAL_UNICAST = Network.parse("2000::/3");
  private static final Network NAT64 = Network.parse("64:ff9b::/96");
  private static final Network SIX_TO_FOUR = Network.parse("2002::/16");
  private static final Network IPV4_COMPATIBLE = Network.parse("::/96");

  private final List<Network> permitted;
  private final boolean inCluster;

  private OutboundAddressPolicy(List<Network> permitted, boolean inCluster) {
    this.permitted = List.copyOf(permitted);
    this.inCluster = inCluster;
  }

  /** Public addresses only. */
  public static OutboundAddressPolicy publicOnly() {
    return new OutboundAddressPolicy(List.of(), false);
  }

  /**
   * Public addresses, and those in the named networks ({@code 10.20.0.0/16}, {@code fd00::/8}).
   *
   * @throws IllegalArgumentException for a network that is not an address and a prefix length
   */
  public static OutboundAddressPolicy permitting(List<String> networks) {
    return new OutboundAddressPolicy(networks.stream().map(Network::parse).toList(), false);
  }

  /**
   * For one named service inside the cluster: any address except this machine's own, link-local
   * ones (where metadata servers answer) and multicast. Cluster networks may use any range, so
   * public ones are not refused.
   */
  public static OutboundAddressPolicy clusterService() {
    return new OutboundAddressPolicy(List.of(), true);
  }

  /** True when a connection must not connect to {@code address}. */
  public boolean refused(InetAddress address) {
    Objects.requireNonNull(address, "address");
    for (Network network : permitted) if (network.contains(address)) return false;
    return inCluster ? neverAService(address) : reserved(address);
  }

  private static boolean neverAService(InetAddress address) {
    if (carriesIpv4(address)) return neverAService(carriedIpv4(address));
    for (Network network : NEVER_A_SERVICE) if (network.contains(address)) return true;
    return false;
  }

  private static boolean reserved(InetAddress address) {
    if (address instanceof Inet4Address) {
      for (Network network : REFUSED_IPV4) if (network.contains(address)) return true;
      return false;
    }
    if (carriesIpv4(address)) return reserved(carriedIpv4(address));
    for (Network network : REFUSED_IPV6) if (network.contains(address)) return true;
    return !GLOBAL_UNICAST.contains(address);
  }

  /** IPv4 written inside IPv6. (Java already turns ::ffff:a.b.c.d into an Inet4Address.) */
  private static boolean carriesIpv4(InetAddress address) {
    return NAT64.contains(address)
        || SIX_TO_FOUR.contains(address)
        || (IPV4_COMPATIBLE.contains(address) && !isUnspecifiedOrLoopback(address.getAddress()));
  }

  private static InetAddress carriedIpv4(InetAddress address) {
    int start = SIX_TO_FOUR.contains(address) ? 2 : 12;
    return ipv4(Arrays.copyOfRange(address.getAddress(), start, start + 4));
  }

  private static boolean isUnspecifiedOrLoopback(byte[] bytes) {
    for (int i = 0; i < 15; i++) if (bytes[i] != 0) return false;
    return bytes[15] == 0 || bytes[15] == 1;
  }

  private static InetAddress ipv4(byte[] bytes) {
    try {
      return InetAddress.getByAddress(bytes);
    } catch (UnknownHostException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  /** An address prefix: {@code 10.0.0.0/8}, {@code fc00::/7}. */
  public record Network(byte[] prefix, int length) {
    public Network {
      prefix = prefix.clone();
    }

    /**
     * @throws IllegalArgumentException unless {@code cidr} is an IP address literal, a slash and a
     *     prefix length that fits it
     */
    public static Network parse(String cidr) {
      String text = Objects.requireNonNull(cidr, "cidr").strip();
      int slash = text.indexOf('/');
      if (slash <= 0 || slash == text.length() - 1)
        throw new IllegalArgumentException(
            "A network is an address and a prefix length, such as 10.20.0.0/16: " + cidr);
      String literal = text.substring(0, slash);
      // Only literals: a name here would be resolved once, at startup, and then trusted.
      if (!literal.matches("[0-9.]+|[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*"))
        throw new IllegalArgumentException("A network's address must be an IP literal: " + cidr);
      byte[] bytes;
      int length;
      try {
        bytes = InetAddress.getByName(literal).getAddress();
        length = Integer.parseInt(text.substring(slash + 1));
      } catch (UnknownHostException | NumberFormatException malformed) {
        throw new IllegalArgumentException("Not a network: " + cidr, malformed);
      }
      if (length < 0 || length > bytes.length * 8)
        throw new IllegalArgumentException("Prefix length out of range: " + cidr);
      return new Network(bytes, length);
    }

    public boolean contains(InetAddress address) {
      byte[] bytes = address.getAddress();
      if (bytes.length != prefix.length) return false;
      int whole = length / 8;
      for (int i = 0; i < whole; i++) if (bytes[i] != prefix[i]) return false;
      int rest = length % 8;
      if (rest == 0) return true;
      int mask = (0xff << (8 - rest)) & 0xff;
      return (bytes[whole] & mask) == (prefix[whole] & mask);
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Network network
          && length == network.length
          && Arrays.equals(prefix, network.prefix);
    }

    @Override
    public int hashCode() {
      return 31 * Arrays.hashCode(prefix) + length;
    }

    @Override
    public String toString() {
      String address;
      try {
        address = InetAddress.getByAddress(prefix).getHostAddress();
      } catch (UnknownHostException impossible) {
        throw new IllegalStateException(impossible);
      }
      return address + "/" + length;
    }
  }
}
