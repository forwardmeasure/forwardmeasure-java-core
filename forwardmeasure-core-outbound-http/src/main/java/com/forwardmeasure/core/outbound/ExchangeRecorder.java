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

import java.io.IOException;

/**
 * Saves what is known about an exchange, at the moments that matter. Each method is called on the
 * exchange's own thread and must return only when its record is saved. If one throws, the
 * connection is reset, the exchange stops, and what it threw is thrown to the caller.
 */
public interface ExchangeRecorder {
  /** An allowed redirect will be followed. Called before connecting to the second host. */
  void followingRedirect(ReplyHead redirect) throws IOException;

  /** The reply is a redirect that is not allowed. Nothing more is sent. */
  void redirectRefused(ReplyHead redirect) throws IOException;

  /**
   * The final headers have arrived. Called before any of the body is given to the caller, and even
   * when the headers contradict each other, in which case the exchange then fails.
   */
  void answered(ReplyHead head) throws IOException;
}
