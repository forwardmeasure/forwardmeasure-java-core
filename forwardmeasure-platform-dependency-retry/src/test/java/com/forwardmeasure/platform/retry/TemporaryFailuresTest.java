/*
 * Licensed to the Apache Software Foundation (ASF) under one or more contributor license
 * agreements. See the NOTICE file distributed with this work for additional information regarding
 * copyright ownership. The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at https://www.apache.org/licenses/LICENSE-2.0 Unless required by applicable
 * law or agreed to in writing, software distributed under the License is distributed on an "AS IS"
 * BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 * for the specific language governing permissions and limitations under the License.
 */
package com.forwardmeasure.platform.retry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.NoHttpResponseException;
import org.apache.hc.core5.http.RequestNotExecutedException;
import org.junit.jupiter.api.Test;

class TemporaryFailuresTest {

  @Test
  void aConnectionThatFailsOrAnAttemptThatTimesOutIsTemporary() {
    for (Throwable failure :
        List.of(
            new ConnectException("Connection refused"),
            new SocketException("Connection reset"),
            new NoRouteToHostException("No route to host"),
            new UnknownHostException("geocoder"),
            new SocketTimeoutException("Read timed out"),
            new HttpTimeoutException("request timed out"),
            new HttpConnectTimeoutException("connect timed out"),
            new UncheckedIOException(new IOException("wrapped", new ConnectException("refused"))),
            new IllegalStateException("outer", new SocketTimeoutException("inner"))))
      assertTrue(TemporaryFailures.connectionFailure(failure), failure.toString());
  }

  /**
   * Apache HttpCore's own connection failures are {@code IOException}s, not {@code
   * SocketException}s: a pooled connection the server had closed answers nothing ({@code
   * NoHttpResponseException}), or the server closes it mid-exchange ({@code
   * ConnectionClosedException}, and its subclass {@code RequestNotExecutedException}). The shared
   * generated clients turn HttpClient's own retry off, so these reach the caller and must count.
   */
  @Test
  void anHttpCoreConnectionThatTheServerClosedIsTemporary() {
    for (Throwable failure :
        List.of(
            new NoHttpResponseException("localhost:8080 failed to respond"),
            new ConnectionClosedException("Premature end of Content-Length delimited message body"),
            new RequestNotExecutedException("Connection is closed"),
            new NoHttpResponseException("failed to respond") {},
            new UncheckedIOException(new NoHttpResponseException("failed to respond")),
            new IllegalStateException("outer", new ConnectionClosedException())))
      assertTrue(TemporaryFailures.connectionFailure(failure), failure.toString());
  }

  @Test
  void anInterruptionOrAnotherFailureIsNot() {
    IOException cyclic = new IOException("first");
    IOException second = new IOException("second", cyclic);
    cyclic.initCause(second);
    for (Throwable failure :
        List.of(
            new InterruptedIOException("stopped"),
            new IOException("stopped", new InterruptedIOException("interrupted")),
            new IOException("disk full"),
            new IllegalArgumentException("bad request"),
            cyclic)) assertFalse(TemporaryFailures.connectionFailure(failure), failure.toString());
    assertFalse(TemporaryFailures.connectionFailure(null));
  }

  @Test
  void anHttpStatusSayingTheDependencyCannotAnswerForNowIsTemporary() {
    for (int status : new int[] {408, 429, 500, 502, 503, 504, 507, 599})
      assertTrue(TemporaryFailures.temporaryHttpStatus(status), Integer.toString(status));
    for (int status : new int[] {0, 200, 301, 400, 401, 403, 404, 409, 422, 501, 505, 600})
      assertFalse(TemporaryFailures.temporaryHttpStatus(status), Integer.toString(status));
  }
}
