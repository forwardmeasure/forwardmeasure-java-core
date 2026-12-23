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

import java.util.List;

/**
 * The thread retrying a dependency was interrupted (the work was cancelled or its process is
 * stopping), so no further attempt is made. The thread's interrupt status is kept set. Its cause is
 * the interruption, or the failure of the attempt that was interrupted; every earlier attempt's
 * failure is suppressed, in order.
 */
public final class DependencyRetryInterruptedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  private final String dependency;
  private final int attempts;

  DependencyRetryInterruptedException(
      String dependency, int attempts, Throwable interruption, List<Exception> earlier) {
    super(
        "Retrying "
            + dependency
            + " was interrupted after "
            + attempts
            + (attempts == 1 ? " attempt" : " attempts"),
        interruption);
    this.dependency = dependency;
    this.attempts = attempts;
    for (Exception failure : earlier) if (failure != interruption) addSuppressed(failure);
  }

  /** The dependency that was being retried, as the caller named it. */
  public String dependency() {
    return dependency;
  }

  /** How many attempts were made before the interruption. */
  public int attempts() {
    return attempts;
  }
}
