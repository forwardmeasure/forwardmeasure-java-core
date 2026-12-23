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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The guard's wait for the client on the Netty this module is built on, which Quarkus runs: its
 * idle handler reads the system clock, so this test takes real seconds. Micronaut's Netty is tested
 * with a clock the test moves.
 */
class IdleCloseGuardTest {
  private static final long WAIT = 2000;

  private final long started = System.nanoTime();
  private final EmbeddedChannel channel = new EmbeddedChannel();
  private int closes;

  private void until(long millis) throws InterruptedException {
    while (System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(millis)) {
      Thread.sleep(20);
      channel.runScheduledPendingTasks();
    }
  }

  @Test
  void theWaitForTheClientStartsWhenTheServerAsksForMore() throws Exception {
    channel.config().setAutoRead(false);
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
    try {
      // The server holds input back past the wait, then reads on half a second before the idle
      // event of its own pause is due (at four seconds).
      until(3500);
      assertEquals(0, closes);
      channel.read();
      until(4800);
      assertEquals(0, closes, "the client was not given the wait to send");
      until(6500);
      assertEquals(1, closes, "a client that stays silent for the wait is still closed");
    } finally {
      channel.finishAndReleaseAll();
    }
  }
}
