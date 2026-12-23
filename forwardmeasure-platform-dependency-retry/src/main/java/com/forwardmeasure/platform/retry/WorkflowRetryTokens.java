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

import java.util.Objects;

/**
 * The platform's dependency-retry setting in a workflow definition's transport retry policy, filled
 * in when the definition is published. The workflow DSL (1.0.3) takes a policy's {@code
 * limit.attempt.count} only as a literal whole number, so a workflow cannot read it from its input;
 * the publisher (OpenWorkflow's workflow publisher, AgentOS's) has the setting in its environment
 * and fills it in, as it fills in the workflow namespace:
 *
 * <pre>
 * retries:
 *   transport:
 *     delay: "@DEPENDENCY_RETRY_INITIAL_BACKOFF@"
 *     backoff: {exponential: {}}
 *     limit: {attempt: {count: "@DEPENDENCY_RETRY_COUNT@"}}
 * </pre>
 *
 * <p>{@value #COUNT_TOKEN} becomes the retries after the first attempt ({@code attempts - 1}: the
 * DSL's count does not include the first run) and {@value #INITIAL_BACKOFF_TOKEN} the initial
 * back-off as an ISO-8601 duration. Each token is written in double quotes, because a bare
 * {@code @} is not valid YAML, and the quotes go with it, so the count is a number. The DSL's
 * exponential back-off doubles the delay on each retry ({@code delay * 2^n}) with no maximum: the
 * setting's maximum back-off and multiplier have no counterpart in the language.
 */
public final class WorkflowRetryTokens {
  /** Stands for the retries after the first attempt: the setting's attempts less one. */
  public static final String COUNT_TOKEN = "@DEPENDENCY_RETRY_COUNT@";

  /** Stands for the setting's initial back-off, an ISO-8601 duration. */
  public static final String INITIAL_BACKOFF_TOKEN = "@DEPENDENCY_RETRY_INITIAL_BACKOFF@";

  private WorkflowRetryTokens() {}

  /**
   * {@code source} with both tokens filled in from {@code retry}; unchanged when it uses neither.
   *
   * @throws IllegalArgumentException when a token is left once rendered (not written in double
   *     quotes); {@code origin} names the document in the message
   */
  public static String render(String origin, String source, DependencyRetry retry) {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(retry, "retry");
    if (!source.contains(COUNT_TOKEN) && !source.contains(INITIAL_BACKOFF_TOKEN)) {
      return source;
    }
    String rendered =
        source
            .replace(quoted(COUNT_TOKEN), Integer.toString(retry.attempts() - 1))
            .replace(quoted(INITIAL_BACKOFF_TOKEN), retry.backoff().initial().toString());
    for (String token : new String[] {COUNT_TOKEN, INITIAL_BACKOFF_TOKEN}) {
      if (rendered.contains(token)) {
        throw new IllegalArgumentException(
            (origin == null ? "A workflow" : origin)
                + " must write "
                + token
                + " in double quotes");
      }
    }
    return rendered;
  }

  private static String quoted(String token) {
    return "\"" + token + "\"";
  }
}
