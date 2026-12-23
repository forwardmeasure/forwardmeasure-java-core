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
package com.forwardmeasure.platform.spring.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.forwardmeasure.platform.server.jaxrs.SlowRequests;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Each request is watched from its arrival until it is answered, however it ends. */
class SpringSlowRequestFilterTest {
  private final SlowRequests watchdog = SlowRequests.shared();
  private final SpringSlowRequestFilter filter = new SpringSlowRequestFilter();

  @Test
  void aRequestIsWatchedWhileItRunsAndNoLongerOnceAnswered() throws Exception {
    int before = watchdog.open();
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(
        new MockHttpServletRequest("GET", "/v1/workflows"),
        response,
        (request, answer) -> {
          assertEquals(before + 1, watchdog.open());
          ((MockHttpServletResponse) answer).setStatus(200);
        });

    assertEquals(before, watchdog.open());
  }

  @Test
  void aRequestThatFailsIsNoLongerWatched() {
    int before = watchdog.open();

    assertThrows(
        ServletException.class,
        () ->
            filter.doFilter(
                new MockHttpServletRequest("POST", "/v1/workflows"),
                new MockHttpServletResponse(),
                (request, answer) -> {
                  throw new ServletException("refused");
                }));

    assertEquals(before, watchdog.open());
  }

  @Test
  void anAsynchronousRequestIsWatchedUntilItsAsyncProcessingCompletes() throws Exception {
    int before = watchdog.open();
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/workflows");
    request.setAsyncSupported(true);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, (started, answer) -> started.startAsync());

    assertEquals(before + 1, watchdog.open());
    ((MockAsyncContext) request.getAsyncContext()).complete();
    assertEquals(before, watchdog.open());
  }
}
