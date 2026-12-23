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
package com.forwardmeasure.platform.quarkus.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.server.jaxrs.ProblemLog;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import com.forwardmeasure.platform.server.jaxrs.RequestProblems;
import io.quarkus.runtime.configuration.MemorySize;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.Handler;
import io.vertx.core.http.HttpVersion;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Objects;
import org.eclipse.microprofile.config.ConfigProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Quarkus's edge of {@link RequestBodyLimit}, the same typed 413 problem as on the other frameworks
 * for any body larger than the limit.
 *
 * <p>A request that declares a larger body is answered with the problem before anything reads it:
 * this filter runs before Quarkus's own check of the declared length (Quarkus runs a filter of
 * higher priority first, and its check is a route of order -2), which would answer a bare 413.
 *
 * <p>A body sent without a length (chunked, or HTTP/2 without {@code content-length}) is counted as
 * it is read instead. Quarkus's own check would end the response with a bare 413 from inside
 * Quarkus REST's body stream ({@code VertxInputStream.read}, once the bytes received pass the limit
 * Quarkus's route of order -2 put on the request as {@value #QUARKUS_READ_LIMIT}), before any
 * handler can write; a second filter, after that route (priority {@value #AFTER_QUARKUS_PRIORITY}),
 * takes that limit off such a request, and {@link QuarkusRequestBodyLimitInterceptor} reads the
 * body through a stream that raises {@link RequestBodyLimit.BodyTooLargeException} past the limit,
 * which the JAX-RS problem mapper answers with the problem, as Spring's filter does. An answer of
 * 413 to a body not read to its end closes the HTTP/1.1 connection (the rest is not read).
 *
 * <p>A service that streams its request bodies has no limit, and neither filter is registered.
 */
@Singleton
public class QuarkusRequestBodyLimit {
  private static final Logger LOG = LoggerFactory.getLogger(QuarkusRequestBodyLimit.class);

  /** Quarkus's body limit, which {@link RequestBodyLimitConfigSource} sets. */
  static final String QUARKUS_LIMIT = "quarkus.http.limits.max-body-size";

  /** Before every other filter: the slow-request watch (10,000), CORS and authentication. */
  static final int PRIORITY = 20_000;

  /**
   * After Quarkus's body-limit route (order -2, a filter's order is minus its priority) and before
   * every route of Quarkus's own and the application's.
   */
  static final int AFTER_QUARKUS_PRIORITY = 1;

  /** The limit Quarkus's route puts on a request without a declared length, for its body stream. */
  static final String QUARKUS_READ_LIMIT = "io.quarkus.max-request-size";

  private final ObjectMapper mapper;

  @Inject
  public QuarkusRequestBodyLimit(ObjectMapper mapper) {
    this.mapper = Objects.requireNonNull(mapper, "mapper");
  }

  void register(@Observes Filters filters) {
    long limit =
        ConfigProvider.getConfig()
            .getOptionalValue(QUARKUS_LIMIT, MemorySize.class)
            .map(MemorySize::asLongValue)
            .orElseGet(RequestBodyLimit::fromEnvironment);
    // A service that streams its request bodies has no limit to refuse a declared length past.
    if (limit == RequestBodyLimit.UNLIMITED) return;
    filters.register(refuse(limit, mapper), PRIORITY);
    filters.register(countWhileRead(), AFTER_QUARKUS_PRIORITY);
  }

  /**
   * The second filter: a request without a declared length is counted as its body is read ({@link
   * QuarkusRequestBodyLimitInterceptor}), not cut off by Quarkus's body stream.
   */
  static Handler<RoutingContext> countWhileRead() {
    return context -> {
      if (context.request().getHeader("Content-Length") == null) {
        context.remove(QUARKUS_READ_LIMIT);
        if (context.request().version() != HttpVersion.HTTP_2) {
          context.addHeadersEndHandler(
              ignored -> {
                // The rest of the body is not read: the connection closes after the answer.
                if (context.response().getStatusCode() == 413 && !context.request().isEnded()) {
                  context.response().putHeader("Connection", "close");
                }
              });
        }
      }
      context.next();
    };
  }

  /** The filter: refuses a declared length past {@code limit}, else hands the request on. */
  static Handler<RoutingContext> refuse(long limit, ObjectMapper mapper) {
    return context -> {
      String declared = context.request().getHeader("Content-Length");
      if (!RequestBodyLimit.declaresMoreThan(declared, limit)) {
        context.next();
        return;
      }
      String correlation = context.request().getHeader(ProblemLog.CORRELATION_HEADER);
      Problem problem =
          RequestProblems.withCorrelation(RequestBodyLimit.problem(limit, declared), correlation);
      ProblemLog.answered(
          LOG,
          context.request().method().name() + " " + context.normalizedPath(),
          correlation,
          problem,
          null);
      String body;
      try {
        body = mapper.writeValueAsString(problem);
      } catch (JsonProcessingException unwritable) {
        LOG.error("The request-body problem could not be written as JSON", unwritable);
        body = "";
      }
      context.response().setStatusCode(413).putHeader("Content-Type", "application/problem+json");
      if (context.request().version() != HttpVersion.HTTP_2) {
        // The unread body is not drained: the connection closes after the answer.
        context.response().putHeader("Connection", "close");
      }
      if (problem.getCorrelationId() != null) {
        context.response().putHeader("X-Correlation-ID", problem.getCorrelationId().toString());
      }
      context.response().end(body);
    };
  }
}
