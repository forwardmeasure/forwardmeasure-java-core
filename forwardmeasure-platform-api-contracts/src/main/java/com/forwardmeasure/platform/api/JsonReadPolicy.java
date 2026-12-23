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
package com.forwardmeasure.platform.api;

/**
 * Numeric and structural parsing safeguards shared by generated clients and HTTP servers. Clients
 * inline these constant values, including clients that use the shared contracts only at generation
 * time.
 */
public final class JsonReadPolicy {
  /** Bound recursive model binding and match Jackson 2's write-side nesting safeguard. */
  public static final int MAX_NESTING_DEPTH = 1_000;

  /** Bound numeric token conversion before coercing to the target model's numeric type. */
  public static final int MAX_NUMBER_LENGTH = 1_000;

  private JsonReadPolicy() {}
}
