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
package com.forwardmeasure.platform.netty.http;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.http2.Http2Connection;
import io.netty.handler.codec.http2.Http2ConnectionHandler;
import io.netty.handler.codec.http2.Http2Exception;
import io.netty.handler.codec.http2.Http2LocalFlowController;
import io.netty.handler.codec.http2.Http2RemoteFlowController;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The idle close of an HTTP connection, kept to the times the server waits for the client.
 *
 * <p>Netty's {@link IdleStateHandler}, as the frameworks configure it, raises its all-idle event
 * when nothing was read or written for the wait, and the framework closes the connection on it
 * (Micronaut's HTTP/1.1 and HTTP/2 handlers, Vert.x's connection). Nothing is written while the
 * server works on an answer, so an answer that takes longer than the wait was cut off. This handler
 * takes the framework's place, with the same waits, and lets the all-idle event through only when
 * the server is waiting for the client:
 *
 * <ul>
 *   <li>for the client to take the answer: bytes are waiting to be sent and none was taken for the
 *       whole wait. Output that moves counts as activity, so a large answer a slow client reads
 *       slowly is never idle (the framework's handler counted only completed writes);
 *   <li>over HTTP/1.1, for the next request or the next piece of a body: the server asked for input
 *       ({@code read}) and none came, and no request whose body has arrived is unanswered ({@link
 *       AnswerLedger});
 *   <li>over HTTP/2, the same per stream: no stream whose request has arrived awaits its answer
 *       (unless its answer is held back because the client's flow-control window is closed), and no
 *       stream holds body bytes the server has not consumed yet.
 * </ul>
 *
 * <p>Otherwise the server is working (on an answer, or on a body it reads more slowly than it
 * arrives, so it stopped reading) and the connection stays open however long that takes; the event
 * is raised again after another wait and decided again. The read and write idle events are passed
 * on unchanged.
 */
public final class IdleCloseGuard extends IdleStateHandler {
  private static final Logger LOG = LoggerFactory.getLogger(IdleCloseGuard.class);

  /** Whether the server asked for input that has not come yet. */
  private boolean readPending;

  private IdleCloseGuard(
      long readerIdleMillis, long writerIdleMillis, long allIdleMillis, boolean readPending) {
    super(true, readerIdleMillis, writerIdleMillis, allIdleMillis, TimeUnit.MILLISECONDS);
    this.readPending = readPending;
  }

  /**
   * Puts a guard in place of the framework's {@link IdleStateHandler} named {@code name}, with the
   * same waits. Does nothing when a guard is already there.
   *
   * @param readPending whether the server has asked for input it has not received yet: true for a
   *     new connection (the server waits for its first request); for a connection already in use,
   *     whether the channel reads on its own ({@code autoRead}), as it does unless the framework
   *     holds input back
   * @return whether the pipeline now has a guard under {@code name}; false when it has no idle
   *     handler there (the framework's idle timeout is off)
   */
  public static boolean install(ChannelPipeline pipeline, String name, boolean readPending) {
    ChannelHandler current = pipeline.get(name);
    if (current instanceof IdleCloseGuard) return true;
    if (!(current instanceof IdleStateHandler framework)) return false;
    pipeline.replace(
        framework,
        name,
        new IdleCloseGuard(
            framework.getReaderIdleTimeInMillis(),
            framework.getWriterIdleTimeInMillis(),
            framework.getAllIdleTimeInMillis(),
            readPending));
    return true;
  }

  @Override
  public void read(ChannelHandlerContext ctx) throws Exception {
    if (!readPending) {
      readPending = true;
      // The wait for the client starts now: what passed while the server held input back is not the
      // client's silence, so an event due at this moment must not close the connection.
      resetReadTimeout();
    }
    super.read(ctx);
  }

  @Override
  public void channelReadComplete(ChannelHandlerContext ctx) throws Exception {
    // Before passing it on: a handler further on, or the channel itself, asks for more in return.
    readPending = false;
    super.channelReadComplete(ctx);
  }

  @Override
  protected void channelIdle(ChannelHandlerContext ctx, IdleStateEvent evt) throws Exception {
    if (evt.state() == IdleState.ALL_IDLE && serverIsWorking(ctx)) {
      LOG.debug(
          "Connection {} carried nothing for {} ms and stays open: the server is still working"
              + " on what it owes the client",
          ctx.channel().remoteAddress(),
          getAllIdleTimeInMillis());
      return;
    }
    super.channelIdle(ctx, evt);
  }

  private boolean serverIsWorking(ChannelHandlerContext ctx) {
    ChannelOutboundBuffer output = ctx.channel().unsafe().outboundBuffer();
    // Output waiting, and none of it taken for the whole wait: the client is not reading.
    if (output != null && output.totalPendingWriteBytes() > 0) return false;
    Http2ConnectionHandler http2 = ctx.pipeline().get(Http2ConnectionHandler.class);
    if (http2 != null) return http2StreamsHoldTheServer(http2.connection());
    AnswerLedger ledger = ctx.pipeline().get(AnswerLedger.class);
    if (ledger != null && ledger.answerOwed()) return true;
    return !readPending;
  }

  private static boolean http2StreamsHoldTheServer(Http2Connection connection) {
    Http2RemoteFlowController towardsClient = connection.remote().flowController();
    Http2LocalFlowController fromClient = connection.local().flowController();
    boolean[] holds = {false};
    try {
      connection.forEachActiveStream(
          stream -> {
            switch (stream.state()) {
              // The request has arrived and the answer is not finished: the server owes it, unless
              // what it wrote waits for the client to open its window.
              case HALF_CLOSED_REMOTE -> holds[0] = !towardsClient.hasFlowControlled(stream);
              // The request is still arriving: the server waits for the client, unless it holds
              // bytes of the body it has not consumed yet.
              case OPEN, HALF_CLOSED_LOCAL -> holds[0] = fromClient.unconsumedBytes(stream) > 0;
              default -> holds[0] = false;
            }
            return !holds[0];
          });
    } catch (Http2Exception unreadable) {
      // The visitor raises nothing; Netty declares it. Close as the framework would.
      LOG.warn("Could not read the HTTP/2 streams of an idle connection; closing it", unreadable);
      return false;
    }
    return holds[0];
  }
}
