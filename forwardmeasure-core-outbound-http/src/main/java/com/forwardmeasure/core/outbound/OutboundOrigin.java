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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Where a request may go: a scheme, a host name and a port, compared exactly. Names only: an
 * address literal would have no certificate name to check and no owner to approve.
 */
public record OutboundOrigin(String scheme, String host, int port) {
  private static final Pattern LABEL = Pattern.compile("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");
  private static final Pattern NUMERIC = Pattern.compile("[0-9]+|0x[0-9a-f]*");

  public OutboundOrigin {
    scheme = Objects.requireNonNull(scheme, "scheme").toLowerCase(Locale.ROOT);
    host = Objects.requireNonNull(host, "host").toLowerCase(Locale.ROOT);
    if (!scheme.equals("https") && !scheme.equals("http"))
      throw new IllegalArgumentException("An origin's scheme is https or http");
    String[] labels = host.split("\\.", -1);
    for (String label : labels)
      if (!LABEL.matcher(label).matches())
        throw new IllegalArgumentException("An origin's host is a DNS name in ASCII");
    if (host.length() > 253 || NUMERIC.matcher(labels[labels.length - 1]).matches())
      throw new IllegalArgumentException("An origin's host is a DNS name, not an address");
    if (port < 1 || port > 65535) throw new IllegalArgumentException("Port out of range");
  }

  /**
   * The origin written as {@code https://host} or {@code https://host:port}.
   *
   * @throws IllegalArgumentException for anything else, such as a path or user information
   */
  public static OutboundOrigin parse(String origin) {
    URI uri;
    try {
      uri = new URI(Objects.requireNonNull(origin, "origin"));
    } catch (URISyntaxException unusable) {
      // Without the cause, whose message repeats what was given.
      throw new IllegalArgumentException("An origin is a scheme, a host and an optional port");
    }
    if (uri.getRawPath() == null
        || !uri.getRawPath().isEmpty()
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null)
      throw new IllegalArgumentException("An origin is a scheme, a host and an optional port");
    return of(uri);
  }

  /**
   * The origin of an absolute address.
   *
   * @throws IllegalArgumentException when it has none, or has user information
   */
  static OutboundOrigin of(URI uri) {
    if (uri.getScheme() == null || uri.getHost() == null || uri.getRawUserInfo() != null)
      throw new IllegalArgumentException("An absolute address without user information is needed");
    return of(uri.getScheme(), uri.getHost(), uri.getPort());
  }

  /** The origin, with the scheme's own port when {@code port} is negative. */
  static OutboundOrigin of(String scheme, String host, int port) {
    return new OutboundOrigin(
        scheme, host, port >= 0 ? port : "https".equalsIgnoreCase(scheme) ? 443 : 80);
  }

  boolean secure() {
    return scheme.equals("https");
  }

  boolean defaultPort() {
    return port == (secure() ? 443 : 80);
  }

  /** Names no host, so that no log does by accident. */
  @Override
  public String toString() {
    return "OutboundOrigin[" + scheme + "]";
  }
}
