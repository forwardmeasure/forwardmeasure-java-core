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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.server.jaxrs.BodyIdleTimeout;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Property;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.context.annotation.Requires;
import io.micronaut.http.server.HttpServerConfiguration;
import io.micronaut.runtime.server.EmbeddedServer;
import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Micronaut's Netty server closes a connection on which nothing arrived (or was sent) for {@code
 * micronaut.server.idle-timeout}; the platform gives it {@link BodyIdleTimeout}'s value. The server
 * here is Micronaut's own, in the test process, with the wait set as a deployment's environment
 * would set it.
 */
class MicronautBodyIdleTimeoutTest {
  /** The setting's value for a test's server, as {@value BodyIdleTimeout#SETTING} would give it. */
  static final String CONFIGURED = "forwardmeasure-test.body-idle-timeout";

  /** The platform's listener, reading {@link #CONFIGURED} instead of the process environment. */
  @Singleton
  @Replaces(MicronautBodyIdleTimeout.class)
  @Requires(property = CONFIGURED)
  static class ConfiguredBodyIdleTimeout extends MicronautBodyIdleTimeout {
    ConfiguredBodyIdleTimeout(@Property(name = CONFIGURED) String setting) {
      super(() -> BodyIdleTimeout.configured(Map.of(BodyIdleTimeout.SETTING, setting)::get));
    }
  }

  private static EmbeddedServer start(String setting) {
    return ApplicationContext.run(
        EmbeddedServer.class,
        Map.of(
            "micronaut.server.port",
            -1,
            "micronaut.server.host",
            "127.0.0.1",
            PausedUploads.ENABLED,
            true,
            CONFIGURED,
            setting));
  }

  @Test
  void aBodyThatPausesLongerThanTheWaitIsCutOff() throws Exception {
    try (EmbeddedServer server = start("PT1S")) {
      int status = PausedUploads.send(server.getPort(), Duration.ofSeconds(2));

      assertNotEquals(200, status);
      Object outcome =
          server
              .getApplicationContext()
              .getBean(PausedUploads.class)
              .outcome
              .get(10, TimeUnit.SECONDS);
      assertInstanceOf(Throwable.class, outcome, "the route did not read the whole body");
    }
  }

  @Test
  void aBodyThatKeepsArrivingCompletesHoweverLongItTakesInAll() throws Exception {
    try (EmbeddedServer server = start("PT3S")) {
      // Two pauses of 2 s each: 4 s in all, longer than the 3 s wait, which is per chunk.
      int status = PausedUploads.send(server.getPort(), Duration.ofSeconds(2));

      assertEquals(200, status);
      assertEquals(
          (long) PausedUploads.CHUNK * PausedUploads.CHUNKS,
          server
              .getApplicationContext()
              .getBean(PausedUploads.class)
              .outcome
              .get(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void theServerIsGivenTheConfiguredWait() {
    try (EmbeddedServer server = start("PT3S")) {
      assertEquals(
          Duration.ofSeconds(3),
          server.getApplicationContext().getBean(HttpServerConfiguration.class).getIdleTimeout());
    }
  }

  @Test
  void micronautIsGivenEightMinutesInsteadOfItsOwnFive() {
    HttpServerConfiguration configuration = new HttpServerConfiguration();
    assertEquals(Duration.ofMinutes(5), configuration.getIdleTimeout(), "Micronaut's own");

    new MicronautBodyIdleTimeout(() -> BodyIdleTimeout.DEFAULT).apply(configuration);

    assertEquals(Duration.ofMinutes(8), configuration.getIdleTimeout());
  }

  @Test
  void aNonPositiveOrUnparseableWaitStopsTheServiceAtStart() {
    for (String refused : new String[] {"PT0S", "-PT1M", "eight minutes"}) {
      IllegalStateException failure =
          assertThrows(
              IllegalStateException.class,
              () ->
                  new MicronautBodyIdleTimeout(
                          () ->
                              BodyIdleTimeout.configured(
                                  Map.of(BodyIdleTimeout.SETTING, refused)::get))
                      .apply(new HttpServerConfiguration()));
      assertTrue(failure.getMessage().contains(BodyIdleTimeout.SETTING), failure.getMessage());
    }
  }
}
