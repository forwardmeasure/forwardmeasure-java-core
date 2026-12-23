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
package com.forwardmeasure.platform.micronaut.http;

import com.forwardmeasure.platform.netty.http.AnswerLedger;
import com.forwardmeasure.platform.netty.http.IdleCloseGuard;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.http.server.netty.NettyServerCustomizer;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import jakarta.inject.Singleton;

/**
 * Keeps Micronaut's idle close ({@code micronaut.server.idle-timeout}, the platform's {@link
 * MicronautBodyIdleTimeout}) to the times the server waits for the client, so it never ends an
 * answer the server is still working on.
 *
 * <p>Micronaut 5.2's Netty server puts an {@code IdleStateHandler} named {@value #IDLE_HANDLER} on
 * every connection (HTTP/1.1, HTTP/2 with prior knowledge, h2c, and either after TLS negotiation)
 * and closes the connection on its all-idle event, in its HTTP/1.1 handler ({@code
 * PipeliningServerHandler}) and its HTTP/2 connection handler alike: so a synchronous request whose
 * answer took longer than the wait was cut off. When each connection's pipeline is built (Netty
 * server customizer, connection role), this replaces that handler with the platform's {@link
 * IdleCloseGuard} with the same waits, and over HTTP/1.1 puts an {@link AnswerLedger} before
 * Micronaut's request handler ({@value #REQUEST_HANDLER}). Over HTTP/2 the guard reads the streams
 * from the connection handler.
 *
 * <p>Only in a service that runs Micronaut's Netty server; this module does not bring one.
 */
@Singleton
@Requires(classes = NettyServerCustomizer.class)
public class MicronautPendingAnswerGuard
    implements BeanCreatedEventListener<NettyServerCustomizer.Registry> {
  /** The name of the idle handler Micronaut puts on a connection. */
  static final String IDLE_HANDLER = "idle-state";

  /** The name of Micronaut's HTTP/1.1 request handler on a connection. */
  static final String REQUEST_HANDLER = "micronaut-inbound-handler";

  @Override
  public NettyServerCustomizer.Registry onCreated(
      BeanCreatedEvent<NettyServerCustomizer.Registry> event) {
    NettyServerCustomizer.Registry registry = event.getBean();
    registry.register(new Customizer(null));
    return registry;
  }

  /** The server's customizer (no channel), and each connection's. */
  private static final class Customizer implements NettyServerCustomizer {
    private static final Customizer NONE = new Customizer(null);

    private final Channel connection;

    private Customizer(Channel connection) {
      this.connection = connection;
    }

    @Override
    public NettyServerCustomizer specializeForChannel(Channel channel, ChannelRole role) {
      if (connection != null) return NONE;
      return role == ChannelRole.CONNECTION ? new Customizer(channel) : this;
    }

    /** The connection's first pipeline: HTTP/1.1, HTTP/2, h2c or after TLS negotiation. */
    @Override
    public void onInitialPipelineBuilt() {
      guard();
    }

    /** HTTP/1.1 handlers added later on an h2c connection that stays on HTTP/1.1. */
    @Override
    public void onStreamPipelineBuilt() {
      guard();
    }

    private void guard() {
      if (connection == null) return;
      ChannelPipeline pipeline = connection.pipeline();
      // A new connection: the server waits for its first request.
      if (!IdleCloseGuard.install(pipeline, IDLE_HANDLER, true)) return;
      if (pipeline.context(REQUEST_HANDLER) != null)
        AnswerLedger.install(pipeline, REQUEST_HANDLER);
    }
  }
}
