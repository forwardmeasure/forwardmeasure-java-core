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

import com.forwardmeasure.platform.server.jaxrs.ProblemLog;
import com.forwardmeasure.platform.server.jaxrs.SlowRequests;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;

/**
 * Spring's edge of {@link SlowRequests}: the first servlet filter, ahead of Spring Security, so a
 * request is watched from its arrival. A servlet request runs on one thread until it is answered,
 * so that thread is named at once. An asynchronous request ends when its async processing does.
 */
public class SpringSlowRequestFilter implements Filter {
  private final SlowRequests watchdog;

  public SpringSlowRequestFilter() {
    this(SlowRequests.shared());
  }

  SpringSlowRequestFilter(SlowRequests watchdog) {
    this.watchdog = Objects.requireNonNull(watchdog, "watchdog");
  }

  @Override
  public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    if (!(request instanceof HttpServletRequest http)
        || !(response instanceof HttpServletResponse answer)) {
      chain.doFilter(request, response);
      return;
    }
    SlowRequests.Request watched =
        watchdog.arrived(
            http.getMethod(), http.getRequestURI(), http.getHeader(ProblemLog.CORRELATION_HEADER));
    watched.handledBy(Thread.currentThread());
    boolean async = false;
    try {
      chain.doFilter(request, response);
      if (http.isAsyncStarted()) {
        async = true;
        http.getAsyncContext()
            .addListener(
                new AsyncListener() {
                  @Override
                  public void onComplete(AsyncEvent event) {
                    watched.ended(answer.getStatus());
                  }

                  @Override
                  public void onTimeout(AsyncEvent event) {
                    watched.ended(answer.getStatus());
                  }

                  @Override
                  public void onError(AsyncEvent event) {
                    watched.ended(answer.getStatus());
                  }

                  @Override
                  public void onStartAsync(AsyncEvent event) {
                    event.getAsyncContext().addListener(this);
                  }
                });
        // The request's own thread is done with it; its stack would no longer say anything.
        watched.handledBy(null);
      }
    } finally {
      if (!async) watched.ended(answer.getStatus());
    }
  }
}
