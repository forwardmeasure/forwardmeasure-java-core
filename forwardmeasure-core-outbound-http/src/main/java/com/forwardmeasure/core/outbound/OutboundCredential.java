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

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A provider's key and how it is sent. The secret is read for each request, so a rotated key is
 * used at once and is not kept here. Nothing prints it.
 */
public final class OutboundCredential {
  /** The header as it is sent. Never logged or shown. */
  record Header(String name, String value) {
    @Override
    public String toString() {
      return "Header[" + name + "]";
    }
  }

  private final String header;
  private final Supplier<String> secret;
  private final Function<String, String> value;

  private OutboundCredential(
      String header, Supplier<String> secret, Function<String, String> value) {
    this.header = header;
    this.secret = Objects.requireNonNull(secret, "secret");
    this.value = value;
  }

  /** HTTP Basic, with the key as the user name and no password, as Companies House expects. */
  public static OutboundCredential basicUserName(Supplier<String> secret) {
    return new OutboundCredential(
        "Authorization",
        secret,
        key ->
            "Basic "
                + Base64.getEncoder().encodeToString((key + ":").getBytes(StandardCharsets.UTF_8)));
  }

  /** A bearer token. */
  public static OutboundCredential bearer(Supplier<String> secret) {
    return new OutboundCredential("Authorization", secret, key -> "Bearer " + key);
  }

  /** The key alone, in a header the provider names. */
  public static OutboundCredential header(String name, Supplier<String> secret) {
    if (!HeaderRules.isName(name) || HeaderRules.ownedByTheConnection(name))
      throw new IllegalArgumentException("Not a header that can carry a key");
    return new OutboundCredential(name, secret, key -> key);
  }

  String headerName() {
    return header;
  }

  /** The header to send now. */
  Header read() throws OutboundFailure {
    String key;
    try {
      key = secret.get();
    } catch (RuntimeException unavailable) {
      throw OutboundFailure.unsent(OutboundFailure.Reason.CREDENTIAL_UNAVAILABLE, unavailable);
    }
    if (key == null || key.isBlank() || !HeaderRules.isValue(key))
      throw OutboundFailure.unsent(OutboundFailure.Reason.CREDENTIAL_UNAVAILABLE, null);
    return new Header(header, value.apply(key));
  }

  @Override
  public String toString() {
    return "OutboundCredential[" + header + "]";
  }
}
