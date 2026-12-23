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
package com.forwardmeasure.platform.quarkus.security;

import com.forwardmeasure.platform.server.jaxrs.ProblemLog;
import com.forwardmeasure.platform.server.jaxrs.SlowRequests;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.Handler;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;

/**
 * Quarkus's edge of {@link SlowRequests}: a route filter that runs when a request arrives, before
 * authentication (Quarkus runs a filter of higher priority first, and authenticates at 200), and
 * ends the request's watch when its answer ends or its connection closes. {@link
 * QuarkusSlowRequestThread} names the worker thread once the request reaches its resource.
 */
@Singleton
public class QuarkusSlowRequests {
  /** Where the request's watch is kept on its routing context. */
  static final String WATCH = SlowRequests.class.getName();

  /** Before CORS (300), authentication (200) and authorization (100). */
  static final int PRIORITY = 10_000;

  void register(@Observes Filters filters) {
    filters.register(watch(SlowRequests.shared()), PRIORITY);
  }

  static Handler<RoutingContext> watch(SlowRequests watchdog) {
    return context -> {
      SlowRequests.Request request =
          watchdog.arrived(
              context.request().method().name(),
              context.normalizedPath(),
              context.request().getHeader(ProblemLog.CORRELATION_HEADER));
      context.put(WATCH, request);
      context.addEndHandler(ended -> request.ended(context.response().getStatusCode()));
      context.next();
    };
  }
}
