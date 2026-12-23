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

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * The failures, decided by type, that say a dependency did not answer for now and may answer a
 * later attempt. A caller combines them with its own client's types (a storage error code, a
 * driver's unavailable exception) in the predicate it gives {@link DependencyRetry#call}.
 */
public final class TemporaryFailures {
  /**
   * Apache HttpCore 5's connection failures, which are {@link IOException}s and not {@link
   * SocketException}s: {@code NoHttpResponseException} (a connection, typically a pooled one the
   * server had already closed, answered nothing) and {@code ConnectionClosedException} (the server
   * closed the connection mid-exchange; its subclass {@code RequestNotExecutedException} says the
   * request was never sent). Matched by the exact names of the failure's class and its
   * superclasses, so this module keeps no dependency (it runs on any classpath, Spark's too) and
   * the match does not depend on which class loader holds HttpCore. The shared generated clients
   * turn HttpClient's own retry off, so these reach the caller's {@link DependencyRetry}.
   */
  private static final Set<String> HTTP_CORE_CONNECTION_FAILURES =
      Set.of(
          "org.apache.hc.core5.http.NoHttpResponseException",
          "org.apache.hc.core5.http.ConnectionClosedException");

  private TemporaryFailures() {}

  /**
   * Whether {@code failure}, or one of its causes, says the connection to the dependency failed:
   * refused, reset, unreachable, a name that did not resolve ({@link SocketException} and its
   * subclasses, {@link UnknownHostException}), closed by the server without an answer or
   * mid-exchange (Apache HttpCore 5's {@code NoHttpResponseException} and {@code
   * ConnectionClosedException}, and their subclasses), or one attempt's own timeout ({@link
   * SocketTimeoutException}, {@link HttpTimeoutException}). An interruption ({@link
   * InterruptedIOException} other than a socket timeout) is never temporary: the work is stopping.
   */
  public static boolean connectionFailure(Throwable failure) {
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
      if (cause instanceof SocketTimeoutException
          || cause instanceof HttpTimeoutException
          || cause instanceof SocketException
          || cause instanceof UnknownHostException
          || httpCoreConnectionFailure(cause)) return true;
      if (cause instanceof InterruptedIOException) return false;
    }
    return false;
  }

  private static boolean httpCoreConnectionFailure(Throwable failure) {
    if (!(failure instanceof IOException)) return false;
    for (Class<?> type = failure.getClass(); type != IOException.class; type = type.getSuperclass())
      if (HTTP_CORE_CONNECTION_FAILURES.contains(type.getName())) return true;
    return false;
  }

  /**
   * Whether an HTTP answer with {@code status} says the dependency cannot answer for now: 408
   * (Request Timeout), 429 (Too Many Requests), or a 5xx other than 501 (Not Implemented) and 505
   * (HTTP Version Not Supported), which say the request will never be served.
   */
  public static boolean temporaryHttpStatus(int status) {
    return status == 408
        || status == 429
        || (status >= 500 && status <= 599 && status != 501 && status != 505);
  }
}
