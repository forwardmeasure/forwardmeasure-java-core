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

import java.util.Locale;
import java.util.Set;

/** Which header names and values may be sent, and which only the transport may set. */
final class HeaderRules {
  /** They decide where a request goes, how it ends, or who it is from. */
  private static final Set<String> TRANSPORT_ONLY =
      Set.of(
          "connection",
          "content-length",
          "expect",
          "host",
          "http2-settings",
          "keep-alive",
          "proxy-connection",
          "te",
          "trailer",
          "transfer-encoding",
          "upgrade");

  private static final Set<String> IDENTIFYING =
      Set.of("authorization", "cookie", "cookie2", "proxy-authorization");

  private HeaderRules() {}

  static boolean ownedByTheConnection(String name) {
    return TRANSPORT_ONLY.contains(name.toLowerCase(Locale.ROOT));
  }

  /** A caller may not send it: the transport sets it, or it would carry an identity. */
  static boolean refusedFromCaller(String name) {
    return ownedByTheConnection(name) || IDENTIFYING.contains(name.toLowerCase(Locale.ROOT));
  }

  static boolean isName(String name) {
    if (name == null || name.isEmpty()) return false;
    return name.chars()
        .allMatch(
            c ->
                (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || "!#$%&'*+-.^_`|~".indexOf(c) >= 0);
  }

  /** Printable ASCII, spaces and tabs: nothing that could start another header. */
  static boolean isValue(String value) {
    return value != null && value.chars().allMatch(c -> c == '\t' || (c >= 0x20 && c < 0x7f));
  }

  /** A path and query as sent: already encoded, with nothing that could end the request line. */
  static boolean isPath(String path) {
    return path != null
        && path.startsWith("/")
        && path.chars().allMatch(c -> c > 0x20 && c < 0x7f && c != '#');
  }
}
