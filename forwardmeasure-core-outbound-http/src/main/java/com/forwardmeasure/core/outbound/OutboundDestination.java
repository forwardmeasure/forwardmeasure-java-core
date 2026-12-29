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

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** One approved destination: what a provider's card allows, checked once here. */
public final class OutboundDestination {
  private final OutboundOrigin origin;
  private final Set<OutboundOrigin> redirects;
  private final String userAgent;
  private final OutboundCredential credential;
  private final boolean internal;

  private OutboundDestination(
      OutboundOrigin origin,
      Set<OutboundOrigin> redirects,
      String userAgent,
      OutboundCredential credential,
      boolean internal) {
    this.origin = Objects.requireNonNull(origin, "origin");
    this.redirects = Set.copyOf(redirects);
    this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
    this.credential = credential;
    this.internal = internal;
    if (userAgent.isBlank() || !HeaderRules.isValue(userAgent))
      throw new IllegalArgumentException("A destination needs a printable user agent");
  }

  /**
   * A provider outside the platform: HTTPS, public addresses only.
   *
   * @param redirects origins that one redirect may lead to; the key is never sent there
   * @param credential the provider's key, or null when it needs none
   */
  public static OutboundDestination provider(
      OutboundOrigin origin,
      Set<OutboundOrigin> redirects,
      String userAgent,
      OutboundCredential credential) {
    if (!origin.secure() || !redirects.stream().allMatch(OutboundOrigin::secure))
      throw new IllegalArgumentException("A provider is reached over https only");
    return new OutboundDestination(origin, redirects, userAgent, credential, false);
  }

  /** One service inside the cluster: no key and no redirect. Plain HTTP is allowed. */
  public static OutboundDestination internal(OutboundOrigin origin, String userAgent) {
    return new OutboundDestination(origin, Set.of(), userAgent, null, true);
  }

  public OutboundOrigin origin() {
    return origin;
  }

  public boolean internal() {
    return internal;
  }

  Set<OutboundOrigin> redirects() {
    return redirects;
  }

  String userAgent() {
    return userAgent;
  }

  Optional<OutboundCredential> credential() {
    return Optional.ofNullable(credential);
  }

  @Override
  public String toString() {
    return "OutboundDestination[" + (internal ? "internal" : "provider") + "]";
  }
}
