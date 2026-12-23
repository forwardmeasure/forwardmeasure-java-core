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

import io.micronaut.context.ApplicationContext;
import io.micronaut.http.server.HttpServerConfiguration;
import io.micronaut.runtime.server.EmbeddedServer;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A Micronaut service started with this module and no setting waits the platform's 8 minutes for
 * the next piece of a body, not Micronaut's own 5. Uses only Micronaut's API, so it also runs
 * against code without the platform's listener (where it sees Micronaut's 5 minutes).
 */
class MicronautBodyIdleTimeoutDefaultTest {
  @Test
  void aMicronautServiceWaitsEightMinutesForTheNextChunk() {
    try (EmbeddedServer server =
        ApplicationContext.run(
            EmbeddedServer.class,
            Map.of("micronaut.server.port", -1, "micronaut.server.host", "127.0.0.1"))) {
      assertEquals(
          Duration.ofMinutes(8),
          server.getApplicationContext().getBean(HttpServerConfiguration.class).getIdleTimeout());
    }
  }
}
