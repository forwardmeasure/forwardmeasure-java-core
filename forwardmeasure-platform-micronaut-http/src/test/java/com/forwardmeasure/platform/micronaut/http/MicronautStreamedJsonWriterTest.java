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

import com.forwardmeasure.platform.server.jaxrs.StreamedJson;
import io.micronaut.core.io.buffer.ByteArrayBufferFactory;
import io.micronaut.core.type.Argument;
import io.micronaut.http.MediaType;
import io.micronaut.http.body.ByteBodyFactory;
import io.micronaut.http.body.CloseableByteBody;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** Micronaut sends a streamed answer as its pieces are written, never as one buffer. */
class MicronautStreamedJsonWriterTest {

  @Test
  void theBodyIsTheAnswerPulledPieceByPiece() throws Exception {
    List<Integer> asked = new ArrayList<>();
    StreamedJson answer =
        StreamedJson.of(
            "test",
            generator -> {
              int page = asked.size();
              asked.add(page);
              if (page == 0) generator.writeStartArray();
              generator.writeNumber(page);
              if (page < 2) return true;
              generator.writeEndArray();
              return false;
            });
    ExecutorService blocking = Executors.newSingleThreadExecutor();
    try {
      MicronautStreamedJsonWriter writer = new MicronautStreamedJsonWriter(blocking);
      assertTrue(
          writer.isWriteable(Argument.of(StreamedJson.class), MediaType.APPLICATION_JSON_TYPE));

      CloseableByteBody body =
          writer.writePiece(
              ByteBodyFactory.createDefault(ByteArrayBufferFactory.INSTANCE),
              null,
              null,
              Argument.of(StreamedJson.class),
              MediaType.APPLICATION_JSON_TYPE,
              answer);
      // Nothing is written until the connection reads the body.
      assertEquals(List.of(), asked);
      try (InputStream stream = body.toInputStream()) {
        assertEquals("[0,1,2]", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
      }
      assertEquals(List.of(0, 1, 2), asked);
    } finally {
      blocking.shutdownNow();
    }
  }

  @Test
  void outsideNettyTheAnswerIsWrittenToTheGivenStream() {
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    new MicronautStreamedJsonWriter(Runnable::run)
        .writeTo(
            Argument.of(StreamedJson.class),
            MediaType.APPLICATION_JSON_TYPE,
            StreamedJson.of(
                "test",
                generator -> {
                  generator.writeStartObject();
                  generator.writeEndObject();
                  return false;
                }),
            null,
            sent);
    assertEquals("{}", sent.toString(StandardCharsets.UTF_8));
  }
}
