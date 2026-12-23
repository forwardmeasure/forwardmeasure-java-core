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

import io.micronaut.context.annotation.Replaces;
import io.micronaut.context.annotation.Requires;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import jakarta.inject.Singleton;

/**
 * A route that binds its whole body, as every service that buffers its bodies does, for a server
 * whose platform body limit is {@value #LIMIT} bytes ({@link SmallLimit}).
 */
@Controller("/v1/bound")
@Requires(property = BoundBodies.ENABLED)
public class BoundBodies {
  /** Turns the route and the small limit on for a test's server. */
  static final String ENABLED = "forwardmeasure-test.bound-bodies";

  /** The platform body limit of such a server. */
  static final long LIMIT = 300;

  /** Answers the length of the body it bound. */
  @Post(consumes = MediaType.APPLICATION_JSON, produces = MediaType.TEXT_PLAIN)
  public String bind(@Body String body) {
    return Integer.toString(body.length());
  }

  /** The platform's limit, {@value #LIMIT} bytes instead of the environment's. */
  @Singleton
  @Replaces(MicronautRequestBodyLimit.class)
  @Requires(property = BoundBodies.ENABLED)
  static class SmallLimit extends MicronautRequestBodyLimit {
    SmallLimit() {
      super(() -> LIMIT);
    }
  }
}
