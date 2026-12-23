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

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/** Routes whose answers take longer than the idle wait, or are larger than a socket holds. */
@Controller("/v1/answers")
@Requires(property = SlowAnswers.ENABLED)
public class SlowAnswers {
  /** Turns the routes on for a test's server. */
  static final String ENABLED = "forwardmeasure-test.slow-answers";

  /** The answer of {@link #slow}: as many bytes as a client can check it received whole. */
  static final int ANSWER_BYTES = 100_000;

  /** Answers {@value #ANSWER_BYTES} bytes after {@code millis} of work, writing nothing before. */
  @Get(uri = "/slow", produces = MediaType.APPLICATION_OCTET_STREAM)
  @ExecuteOn(TaskExecutors.BLOCKING)
  public byte[] slow(@QueryValue long millis) throws InterruptedException {
    Thread.sleep(millis);
    byte[] answer = new byte[ANSWER_BYTES];
    Arrays.fill(answer, (byte) 'a');
    return answer;
  }

  /**
   * Reads the first 64 KiB of the body, works {@code millis}, then reads the rest: the body arrives
   * faster than the server takes it. Answers the byte count read.
   */
  @Post(
      uri = "/read-slowly",
      consumes = MediaType.APPLICATION_OCTET_STREAM,
      produces = MediaType.TEXT_PLAIN)
  @ExecuteOn(TaskExecutors.BLOCKING)
  public String readSlowly(@Body InputStream body, @QueryValue long millis) throws Exception {
    try (body) {
      long read = body.readNBytes(64 * 1024).length;
      Thread.sleep(millis);
      read += body.transferTo(OutputStream.nullOutputStream());
      return Long.toString(read);
    }
  }

  /** Answers {@code bytes} bytes at once. */
  @Get(uri = "/large", produces = MediaType.APPLICATION_OCTET_STREAM)
  public byte[] large(@QueryValue int bytes) {
    return new byte[bytes];
  }
}
