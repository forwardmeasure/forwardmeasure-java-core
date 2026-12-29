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

import java.io.IOException;
import java.util.Objects;

/**
 * Why an exchange gave no complete reply. It never holds the address, request, reply, key or the
 * library's own message, any of which could name a person: only the kind of the underlying error.
 */
public final class OutboundFailure extends IOException {
  private static final long serialVersionUID = 1L;

  /** What stopped it. */
  public enum Reason {
    /** The request is not one this destination allows. */
    REQUEST_NOT_ALLOWED("the request is not allowed for its destination"),
    /**
     * The exchange was used before, or was closed. This says nothing about its first request, which
     * may have been sent: that request's own outcome does.
     */
    ALREADY_USED("an exchange sends one request"),
    CREDENTIAL_UNAVAILABLE("the provider's key is not available"),
    HOST_NOT_FOUND("the destination's name could not be resolved"),
    ADDRESS_REFUSED("the destination's name resolves to a refused address"),
    CONNECT_FAILED("no connection could be made"),
    TLS_FAILED("the connection could not be secured"),
    /** The connection broke before the reply's headers were complete. */
    NO_ANSWER("the connection ended before an answer"),
    /** The connection moved no data for the silence period. */
    SILENT("the connection moved no data for the silence period"),
    /** The reply's body broke off. */
    REPLY_BROKEN("the reply broke off"),
    REDIRECT_REFUSED("the destination redirected somewhere that is not allowed"),
    CANCELLED("the exchange was cancelled");

    private final String text;

    Reason(String text) {
      this.text = text;
    }
  }

  private final Reason reason;
  private final int request;
  private final boolean mayHaveBeenSent;
  private final boolean answered;

  private OutboundFailure(
      Reason reason, int request, boolean mayHaveBeenSent, boolean answered, Throwable from) {
    super(
        "Outbound request failed: "
            + reason.text
            + (from == null ? "" : " (" + from.getClass().getSimpleName() + ")"));
    this.reason = Objects.requireNonNull(reason, "reason");
    this.request = request;
    this.mayHaveBeenSent = mayHaveBeenSent;
    this.answered = answered;
  }

  /** Nothing at all was sent. */
  static OutboundFailure unsent(Reason reason, Throwable from) {
    return new OutboundFailure(reason, 1, false, false, from);
  }

  static OutboundFailure of(
      Reason reason, int request, boolean mayHaveBeenSent, boolean answered, Throwable from) {
    return new OutboundFailure(reason, request, mayHaveBeenSent, answered, from);
  }

  public Reason reason() {
    return reason;
  }

  /** Which request failed: 1 for the first, 2 for the one that followed a redirect. */
  public int request() {
    return request;
  }

  /** False only when none of that request was given to the network. */
  public boolean mayHaveBeenSent() {
    return mayHaveBeenSent;
  }

  /** Whether that request's reply headers had arrived. */
  public boolean answered() {
    return answered;
  }
}
