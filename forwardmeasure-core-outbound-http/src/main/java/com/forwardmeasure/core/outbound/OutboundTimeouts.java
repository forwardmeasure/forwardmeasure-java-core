/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.core.outbound;

import java.time.Duration;
import java.util.Objects;

/**
 * The two waits the platform sets. Neither limits a request's total time or size.
 *
 * @param connect how long one address may take to accept a connection
 * @param silence how long a connection may move no data at all before it counts as lost, while
 *     securing it, sending or receiving
 */
public record OutboundTimeouts(Duration connect, Duration silence) {
  public OutboundTimeouts {
    check(connect, "connect");
    check(silence, "silence");
  }

  private static void check(Duration value, String name) {
    Objects.requireNonNull(value, name);
    // Zero means "for ever" to a socket, and a socket counts milliseconds in an int.
    if (value.compareTo(Duration.ofMillis(1)) < 0
        || value.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) > 0)
      throw new IllegalArgumentException(
          "The " + name + " timeout must be from one millisecond to " + Integer.MAX_VALUE);
  }

  int connectMillis() {
    return (int) connect.toMillis();
  }

  int silenceMillis() {
    return (int) silence.toMillis();
  }
}
