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

import com.forwardmeasure.platform.netty.http.AnswerLedger;
import com.forwardmeasure.platform.netty.http.IdleCloseGuard;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerAdapter;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.Handler;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpVersion;
import io.vertx.core.net.impl.ConnectionBase;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps Vert.x's connection idle close ({@code quarkus.http.idle-timeout}) to the times the server
 * waits for the client, so it never ends an answer the server is still working on.
 *
 * <p>Vert.x 4.5 puts an {@code IdleStateHandler} named {@value #IDLE_HANDLER} on every HTTP/1.1 and
 * HTTP/2 connection and closes the connection on any of its events ({@code
 * ConnectionBase.handleIdle}), whatever the connection is doing: a synchronous request whose answer
 * took longer than the idle timeout (Quarkus's 30 minutes, or the platform's body wait when longer)
 * was cut off. Quarkus offers no hook on a new connection, so the first request on each connection
 * replaces that handler with the platform's {@link IdleCloseGuard}, with the same waits, and over
 * HTTP/1.1 puts an {@link AnswerLedger} before Vert.x's connection handler ({@value
 * #CONNECTION_HANDLER}), recording the request under way. A connection upgraded to HTTP/2 in clear
 * text (h2c) is rebuilt by Vert.x once the upgrading request has arrived, which drops the guard;
 * {@link UpgradeWatch} guards the rebuilt pipeline. Until then the connection has no answer to owe,
 * and Vert.x's own handler applies as before. This runs first among the filters, on the
 * connection's event loop, while the request's head is being read, so the request's last content
 * passes the ledger; should it not, the request's own end says whether it has arrived.
 *
 * <p>The connection's Netty channel is reached through Vert.x's connection implementation ({@code
 * io.vertx.core.net.impl.ConnectionBase}), the only access Vert.x 4.5 has; a connection of another
 * kind keeps Vert.x's handler, and that is logged (once).
 */
@Singleton
public class QuarkusPendingAnswerGuard {
  private static final Logger LOG = LoggerFactory.getLogger(QuarkusPendingAnswerGuard.class);

  /** Whether a connection of another kind was logged (once, not on every request). */
  private static final AtomicBoolean UNGUARDED_LOGGED = new AtomicBoolean();

  /** The name of the idle handler Vert.x puts on a connection. */
  static final String IDLE_HANDLER = "idle";

  /** The name of Vert.x's handler of an HTTP/1.1 connection. */
  static final String CONNECTION_HANDLER = "handler";

  /** The name of Vert.x's handler of an HTTP/1.1 connection that may upgrade to HTTP/2 (h2c). */
  static final String H2C_UPGRADE_HANDLER = "h2c";

  /** Before every other filter, the body limit's (20,000) included. */
  static final int PRIORITY = 30_000;

  void register(@Observes Filters filters) {
    filters.register(guard(), PRIORITY);
  }

  /** The filter: guards the request's connection, then hands the request on. */
  static Handler<RoutingContext> guard() {
    return context -> {
      guard(context.request());
      context.next();
    };
  }

  static void guard(HttpServerRequest request) {
    if (!(request.connection() instanceof ConnectionBase connection)) {
      if (UNGUARDED_LOGGED.getAndSet(true)) return;
      LOG.warn(
          "The connection of {} {} is a {}, not a Vert.x connection; its idle close stays Vert.x's"
              + " own and can end an answer that takes longer than the idle timeout",
          request.method(),
          request.path(),
          request.connection() == null ? "null" : request.connection().getClass().getName());
      return;
    }
    ChannelPipeline pipeline = connection.channel().pipeline();
    if (pipeline.get(IDLE_HANDLER) instanceof IdleCloseGuard) return;
    // In use: the channel reads unless Vert.x holds input back.
    if (!IdleCloseGuard.install(
        pipeline, IDLE_HANDLER, connection.channel().config().isAutoRead())) {
      return;
    }
    if (request.version() == HttpVersion.HTTP_2) {
      // The request that upgraded the connection (h2c): once it has arrived, Vert.x removes every
      // handler but its HTTP/2 one, the guard included, and adds an idle handler of its own.
      if (pipeline.get(H2C_UPGRADE_HANDLER) != null && pipeline.get(UpgradeWatch.class) == null) {
        pipeline.addBefore(CONNECTION_HANDLER, UpgradeWatch.NAME, new UpgradeWatch());
      }
      return;
    }
    if (pipeline.context(CONNECTION_HANDLER) == null) return;
    AnswerLedger.Installed ledger = AnswerLedger.install(pipeline, CONNECTION_HANDLER);
    if (ledger.added()) ledger.ledger().underWay(request::isEnded);
  }

  /**
   * Removed by Vert.x with the guard when it rebuilds an upgraded connection's pipeline for HTTP/2;
   * then guards the rebuilt pipeline, once Vert.x has added its idle handler (later on the same
   * event loop, so before any idle event).
   */
  static final class UpgradeWatch extends ChannelHandlerAdapter {
    static final String NAME = "forwardmeasure-h2c-upgrade-watch";

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) {
      Channel channel = ctx.channel();
      channel
          .eventLoop()
          .execute(
              () -> {
                if (channel.isActive()
                    && !IdleCloseGuard.install(
                        channel.pipeline(), IDLE_HANDLER, channel.config().isAutoRead())) {
                  LOG.debug("The upgraded connection {} has no idle handler", channel);
                }
              });
    }
  }
}
