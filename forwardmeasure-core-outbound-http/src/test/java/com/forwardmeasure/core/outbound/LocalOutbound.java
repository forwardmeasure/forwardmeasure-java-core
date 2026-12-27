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
import java.util.HashMap;
import java.util.Map;
import javax.net.ssl.SSLContext;

/**
 * The real transport, led to servers on this machine. It differs from the one in use only in which
 * certificates it trusts and what the given names resolve to.
 */
public final class LocalOutbound {
  private LocalOutbound() {}

  public static OutboundHttp to(OutboundTimeouts timeouts, SSLContext trust, String... names) {
    Map<String, InetAddress[]> addresses = new HashMap<>();
    for (String name : names)
      addresses.put(name, new InetAddress[] {InetAddress.getLoopbackAddress()});
    var resolver = new FixedNames(addresses);
    return new OutboundHttp(timeouts, trust, resolver, resolver);
  }
}
