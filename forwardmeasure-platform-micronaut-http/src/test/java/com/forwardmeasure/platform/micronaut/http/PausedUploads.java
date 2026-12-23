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
import io.micronaut.http.annotation.Post;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * An upload route that reads its body from the request stream, as a streaming service does, and the
 * client that sends a body with pauses.
 */
@Controller("/v1/uploads")
@Requires(property = PausedUploads.ENABLED)
public class PausedUploads {
  /** Turns the route on for a test's server. */
  static final String ENABLED = "forwardmeasure-test.paused-uploads";

  static final int CHUNK = 1024;
  static final int CHUNKS = 3;

  /** What the route saw: the byte count it read, or the failure. */
  final CompletableFuture<Object> outcome = new CompletableFuture<>();

  @Post(consumes = MediaType.APPLICATION_OCTET_STREAM, produces = MediaType.TEXT_PLAIN)
  @ExecuteOn(TaskExecutors.BLOCKING)
  public String upload(@Body InputStream body) throws Exception {
    try (body) {
      long read = body.transferTo(OutputStream.nullOutputStream());
      outcome.complete(read);
      return Long.toString(read);
    } catch (Exception failed) {
      outcome.complete(failed);
      throw failed;
    }
  }

  /**
   * Sends a body of {@value #CHUNKS} chunks with {@code pause} between them, and returns the
   * response's status code, or -1 when the server cut the connection.
   */
  static int send(int port, Duration pause) throws Exception {
    byte[] chunk = new byte[CHUNK];
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(30_000);
      OutputStream out = socket.getOutputStream();
      out.write(
          ("POST /v1/uploads HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                  + "Content-Type: application/octet-stream\r\nContent-Length: "
                  + CHUNK * CHUNKS
                  + "\r\nConnection: close\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.write(chunk);
      out.flush();
      for (int sent = 1; sent < CHUNKS; sent++) {
        Thread.sleep(pause.toMillis());
        out.write(chunk);
        out.flush();
      }
      String statusLine =
          new BufferedReader(
                  new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
              .readLine();
      // "HTTP/1.1 200 OK"; Tomcat sends no reason phrase.
      return statusLine == null ? -1 : Integer.parseInt(statusLine.split(" ")[1]);
    } catch (SocketException cut) {
      return -1;
    }
  }
}
