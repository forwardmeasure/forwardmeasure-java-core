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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class WorkflowRetryTokensTest {
  private static final String POLICY =
      """
      retries:
        transport:
          delay: "@DEPENDENCY_RETRY_INITIAL_BACKOFF@"
          backoff: {exponential: {}}
          limit: {attempt: {count: "@DEPENDENCY_RETRY_COUNT@"}}
      """;

  @Test
  void theTokensBecomeTheSettingsRetriesAndInitialBackoff() {
    var retry =
        DependencyRetry.fromEnvironment(
            Map.of(
                DependencyRetry.ATTEMPTS, "3",
                DependencyRetry.INITIAL_BACKOFF, "PT0.5S",
                DependencyRetry.MAXIMUM_BACKOFF, "PT5S"));
    assertEquals(
        """
        retries:
          transport:
            delay: PT0.5S
            backoff: {exponential: {}}
            limit: {attempt: {count: 2}}
        """,
        WorkflowRetryTokens.render("policy.yaml", POLICY, retry));
  }

  @Test
  void unsetTheyAreThePlatformDefaults() {
    String rendered = WorkflowRetryTokens.render("policy.yaml", POLICY, DependencyRetry.DEFAULTS);
    assertTrue(rendered.contains("delay: PT1S"), rendered);
    assertTrue(rendered.contains("count: 9}"), rendered);
  }

  @Test
  void aSourceWithoutTokensIsLeftAsItIs() {
    String source = "document: {dsl: 1.0.3}\n";
    assertSame(source, WorkflowRetryTokens.render("plain.yaml", source, DependencyRetry.DEFAULTS));
  }

  @Test
  void aTokenOutsideDoubleQuotesIsRefusedNamingTheDocument() {
    var refused =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                WorkflowRetryTokens.render(
                    "policy.yaml",
                    "limit: {attempt: {count: '@DEPENDENCY_RETRY_COUNT@'}}",
                    DependencyRetry.DEFAULTS));
    assertTrue(refused.getMessage().contains("policy.yaml"), refused.getMessage());
    assertTrue(refused.getMessage().contains(WorkflowRetryTokens.COUNT_TOKEN));
  }
}
