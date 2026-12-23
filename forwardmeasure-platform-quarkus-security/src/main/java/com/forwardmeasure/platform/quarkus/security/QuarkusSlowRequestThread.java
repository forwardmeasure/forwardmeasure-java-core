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

import com.forwardmeasure.platform.server.jaxrs.SlowRequests;
import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.vertx.core.Context;
import io.vertx.ext.web.RoutingContext;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.ext.Provider;

/**
 * Names the thread working on a request for {@link SlowRequests}, so a slow one logs that thread's
 * stack. It runs once the request has matched its resource, after authentication, on the thread the
 * resource runs on. An event-loop thread is never named: it serves every request, so its stack says
 * nothing about this one.
 */
@Provider
@Priority(Priorities.AUTHENTICATION - 100)
public class QuarkusSlowRequestThread implements ContainerRequestFilter {
  private final CurrentVertxRequest current;

  @Inject
  public QuarkusSlowRequestThread(CurrentVertxRequest current) {
    this.current = current;
  }

  @Override
  public void filter(ContainerRequestContext requestContext) {
    RoutingContext routing = current.getCurrent();
    if (routing == null || Context.isOnEventLoopThread()) return;
    if (routing.get(QuarkusSlowRequests.WATCH) instanceof SlowRequests.Request request) {
      request.handledBy(Thread.currentThread());
    }
  }
}
