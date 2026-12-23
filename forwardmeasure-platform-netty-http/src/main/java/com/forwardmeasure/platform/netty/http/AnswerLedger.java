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

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpStatusClass;
import io.netty.handler.codec.http.LastHttpContent;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;

/**
 * The HTTP/1.1 requests of a connection whose answers are not finished, for {@link IdleCloseGuard}:
 * whether the server owes the client an answer to a request that has fully arrived. It sits between
 * the framework's HTTP codec and its request handler, so it sees the decoded requests coming in and
 * the answers going out.
 *
 * <p>A request is recorded when its head arrives; its body is complete when the request's last
 * content arrives (in HTTP/1.1 a body ends before the next request's head, so the last content
 * belongs to the latest head); it is done when its answer's last content is written (answers go out
 * in request order). Interim answers ({@code 100 Continue}) are not answers; {@code 101 Switching
 * Protocols} is (the connection then carries another protocol).
 */
public final class AnswerLedger extends ChannelDuplexHandler {
  /** The name it is added under. */
  public static final String NAME = "forwardmeasure-answer-ledger";

  private static final class Request {
    /** Whether the request's last content has passed this handler. */
    private boolean arrived;

    /** For a request whose head passed before the ledger was added: whether it has ended. */
    private final BooleanSupplier ended;

    private Request(BooleanSupplier ended) {
      this.ended = ended;
    }

    private boolean arrived() {
      return arrived || (ended != null && ended.getAsBoolean());
    }
  }

  /** The requests whose answers are not finished, oldest first. */
  private final Deque<Request> unanswered = new ArrayDeque<>();

  /** Whether an interim answer's head was written and its last content is still to come. */
  private boolean interimAnswer;

  private AnswerLedger() {}

  /**
   * The ledger of {@code pipeline}, added just before the framework's handler named {@code before}
   * when it has none yet.
   *
   * @return the ledger, and whether it was added now (so requests already under way are not on it)
   */
  public static Installed install(ChannelPipeline pipeline, String before) {
    AnswerLedger existing = pipeline.get(AnswerLedger.class);
    if (existing != null) return new Installed(existing, false);
    AnswerLedger ledger = new AnswerLedger();
    pipeline.addBefore(before, NAME, ledger);
    return new Installed(ledger, true);
  }

  /** A ledger and whether {@link #install} added it. */
  public record Installed(AnswerLedger ledger, boolean added) {}

  /**
   * Records a request whose head passed before the ledger was added (the framework's handler is
   * already working on it): {@code ended} says whether its body has ended, until the ledger sees
   * its last content itself.
   */
  public void underWay(BooleanSupplier ended) {
    unanswered.addLast(new Request(ended));
  }

  /** Whether the server owes an answer to a request that has fully arrived. */
  boolean answerOwed() {
    for (Request request : unanswered) {
      if (request.arrived()) return true;
    }
    return false;
  }

  @Override
  public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
    if (msg instanceof HttpRequest) unanswered.addLast(new Request(null));
    if (msg instanceof LastHttpContent && !unanswered.isEmpty())
      unanswered.peekLast().arrived = true;
    super.channelRead(ctx, msg);
  }

  @Override
  public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise)
      throws Exception {
    boolean interim =
        msg instanceof HttpResponse response
            && response.status().codeClass() == HttpStatusClass.INFORMATIONAL
            && response.status().code() != HttpResponseStatus.SWITCHING_PROTOCOLS.code();
    if (interim && !(msg instanceof LastHttpContent)) {
      interimAnswer = true;
    } else if (msg instanceof LastHttpContent) {
      if (interimAnswer) {
        interimAnswer = false;
      } else if (!interim) {
        unanswered.pollFirst();
      }
    }
    super.write(ctx, msg, promise);
  }
}
