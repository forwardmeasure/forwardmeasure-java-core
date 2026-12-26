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

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;

/**
 * Resolves a name at connection time and refuses it when any of its addresses is refused. The
 * connection is made to exactly the addresses checked here, so a name that answers differently a
 * second time cannot lead anywhere else.
 */
public final class VettingDnsResolver implements DnsResolver {
  private final OutboundAddressPolicy policy;
  private final DnsResolver names;

  /** Checks what the system's resolver answers. */
  public VettingDnsResolver(OutboundAddressPolicy policy) {
    this(policy, SystemDefaultDnsResolver.INSTANCE);
  }

  /** Checks what {@code names} answers. */
  public VettingDnsResolver(OutboundAddressPolicy policy, DnsResolver names) {
    this.policy = Objects.requireNonNull(policy, "policy");
    this.names = Objects.requireNonNull(names, "names");
  }

  @Override
  public InetAddress[] resolve(String host) throws UnknownHostException {
    InetAddress[] addresses = names.resolve(bare(host));
    if (addresses == null || addresses.length == 0)
      throw new UnknownHostException("The name has no address");
    // A copy, so that what was checked is what is returned.
    InetAddress[] checked = addresses.clone();
    for (InetAddress address : checked)
      if (policy.refused(address)) throw new RefusedAddressException(address);
    return checked;
  }

  @Override
  public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
    return Arrays.stream(resolve(host))
        .map(address -> new InetSocketAddress(address, port))
        .toList();
  }

  @Override
  public String resolveCanonicalHostname(String host) throws UnknownHostException {
    return names.resolveCanonicalHostname(host);
  }

  private static String bare(String host) {
    return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
  }
}
