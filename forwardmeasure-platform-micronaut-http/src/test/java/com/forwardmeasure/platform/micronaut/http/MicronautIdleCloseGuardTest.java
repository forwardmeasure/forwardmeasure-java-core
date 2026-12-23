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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.netty.http.IdleCloseGuard;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The guard's wait for the client, on Netty's in-memory channel with a clock the test moves: here,
 * because Micronaut's Netty (4.2) takes the idle wait from that clock and the guard's own (4.1)
 * does not.
 */
class MicronautIdleCloseGuardTest {
  private static final long WAIT = 1000;

  private final EmbeddedChannel channel = new EmbeddedChannel();
  private int closes;

  @BeforeEach
  void guardAConnectionWhoseInputTheServerHoldsBack() {
    channel.config().setAutoRead(false);
    channel.freezeTime();
    channel
        .pipeline()
        .addLast("idle", new IdleStateHandler(true, 0, 0, WAIT, TimeUnit.MILLISECONDS))
        .addLast(
            new ChannelInboundHandlerAdapter() {
              @Override
              public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
                if (event instanceof IdleStateEvent) closes++;
              }
            });
    assertTrue(IdleCloseGuard.install(channel.pipeline(), "idle", false));
  }

  @AfterEach
  void close() {
    channel.finishAndReleaseAll();
  }

  private void pass(long millis) {
    channel.advanceTimeBy(millis, TimeUnit.MILLISECONDS);
    channel.runScheduledPendingTasks();
  }

  @Test
  void aServerThatHoldsInputBackIsNeverIdle() {
    for (int i = 0; i < 5; i++) pass(WAIT);
    assertEquals(0, closes);
  }

  @Test
  void theWaitForTheClientStartsWhenTheServerAsksForMore() {
    pass(WAIT);
    pass(WAIT - 1);
    // The server reads on, a millisecond before the idle event of its own pause is due.
    channel.read();
    pass(1);
    assertEquals(0, closes, "the client was given no time to send");

    pass(WAIT - 2);
    assertEquals(0, closes);
    pass(1);
    assertEquals(1, closes, "a client that stays silent for the wait is still closed");
  }
}
