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
package com.forwardmeasure.core.server.jaxrs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.forwardmeasure.openworkflow.common.model.Problem;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** An answer written piece by piece: one piece in memory, never the whole answer. */
class StreamedJsonTest {

  /** Three pages of models, as a store would serve them; records when each page was asked for. */
  private static final class Pages implements JsonStream {
    private final List<String> events;
    private final ByteArrayOutputStream sent;
    private final int pages;
    private int next;

    Pages(int pages, List<String> events, ByteArrayOutputStream sent) {
      this.pages = pages;
      this.events = events;
      this.sent = sent;
    }

    @Override
    public boolean writeNext(JsonGenerator generator) throws IOException {
      if (next == 0) {
        generator.writeStartObject();
        generator.writeArrayFieldStart("items");
      }
      events.add("page " + (next + 1) + " asked; sent so far: " + sent.size());
      generator.writeObject(problem(next));
      next++;
      if (next < pages) return true;
      generator.writeEndArray();
      generator.writeEndObject();
      return false;
    }
  }

  private static Problem problem(int page) {
    Problem problem = new Problem();
    problem.setTitle("page " + (page + 1));
    problem.setStatus(400 + page);
    problem.setType("urn:test:" + page);
    return problem;
  }

  private static String whole(int pages) throws JsonProcessingException {
    List<Problem> items = new ArrayList<>();
    for (int i = 0; i < pages; i++) items.add(problem(i));
    return StreamedJson.mapper().writeValueAsString(java.util.Map.of("items", items));
  }

  @Test
  void eachPageReachesTheResponseBeforeTheNextIsAskedFor() throws IOException {
    List<String> events = new ArrayList<>();
    ByteArrayOutputStream sent = new ByteArrayOutputStream();

    StreamedJson.of("test", new Pages(3, events, sent)).writeTo(sent);

    assertEquals(whole(3), sent.toString(StandardCharsets.UTF_8));
    assertEquals("page 1 asked; sent so far: 0", events.get(0));
    int afterFirst = Integer.parseInt(events.get(1).replaceAll(".*: ", ""));
    int afterSecond = Integer.parseInt(events.get(2).replaceAll(".*: ", ""));
    assertTrue(afterFirst > 0, events.toString());
    assertTrue(afterSecond > afterFirst, events.toString());
  }

  @Test
  void theOpenedStreamWritesTheNextPageOnlyWhenItsReaderHasTakenTheLast() throws IOException {
    List<String> events = new ArrayList<>();
    ByteArrayOutputStream taken = new ByteArrayOutputStream();
    try (InputStream stream = StreamedJson.of("test", new Pages(3, events, taken)).open()) {
      int first = stream.read();
      taken.write(first);
      assertEquals(List.of("page 1 asked; sent so far: 0"), events);
      // Everything page 1 wrote is served before page 2 is asked for.
      int available = stream.available();
      taken.write(stream.readNBytes(available));
      assertEquals(1, events.size());
      taken.write(stream.read());
      assertEquals(2, events.size());
      assertEquals("page 2 asked; sent so far: " + (available + 1), events.get(1));
      taken.write(stream.readAllBytes());
    }
    assertEquals(whole(3), taken.toString(StandardCharsets.UTF_8));
  }

  @Test
  void aFailureCutsTheAnswerShortWithItsDocumentStillOpen() {
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    IOException outage = new IOException("the store went away");
    JsonStream failing =
        new JsonStream() {
          private int calls;

          @Override
          public boolean writeNext(JsonGenerator generator) throws IOException {
            if (calls++ == 0) {
              generator.writeStartArray();
              generator.writeObject(problem(0));
              return true;
            }
            throw outage;
          }
        };

    IOException thrown =
        assertThrows(IOException.class, () -> StreamedJson.of("test", failing).writeTo(sent));

    assertSame(outage, thrown);
    String text = sent.toString(StandardCharsets.UTF_8);
    assertTrue(text.startsWith("[{"), text);
    assertTrue(text.endsWith("}"), text);
    assertThrows(JsonProcessingException.class, () -> StreamedJson.mapper().readTree(text + " "));
  }

  @Test
  void anAnswerThatEndsWithItsDocumentOpenIsRefused() {
    JsonStream unfinished =
        generator -> {
          generator.writeStartArray();
          return false;
        };
    assertThrows(
        IllegalStateException.class,
        () -> StreamedJson.of("test", unfinished).writeTo(new ByteArrayOutputStream()));
    assertThrows(
        IllegalStateException.class,
        () -> StreamedJson.of("test", unfinished).open().readAllBytes());
  }

  @Test
  void anAnswerIsWrittenOnce() throws IOException {
    StreamedJson answer =
        StreamedJson.of(
            "test",
            generator -> {
              generator.writeStartArray();
              generator.writeEndArray();
              return false;
            });
    answer.writeTo(new ByteArrayOutputStream());
    assertThrows(IllegalStateException.class, answer::open);
  }

  @Test
  void timesAreWrittenAsTheFrameworksWriteThem() throws IOException {
    OffsetDateTime at = OffsetDateTime.of(2026, 11, 21, 23, 5, 0, 0, ZoneOffset.UTC);
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    StreamedJson.of(
            "test",
            generator -> {
              generator.writeObject(java.util.Map.of("at", at, "day", at.toLocalDate()));
              return false;
            })
        .writeTo(sent);
    String text = sent.toString(StandardCharsets.UTF_8);
    assertTrue(text.contains("\"at\":\"2026-11-21T23:05:00Z\""), text);
    assertTrue(text.contains("\"day\":\"2026-11-21\""), text);
  }

  @Test
  void theJaxRsWriterWritesTheAnswerToTheEntityStream() throws IOException {
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    StreamedJsonWriter writer = new StreamedJsonWriter();
    StreamedJson answer = StreamedJson.of("test", new Pages(2, new ArrayList<>(), sent));

    assertTrue(writer.isWriteable(StreamedJson.class, StreamedJson.class, null, null));
    assertEquals(-1, writer.getSize(answer, StreamedJson.class, null, null, null));
    writer.writeTo(answer, StreamedJson.class, null, null, null, null, sent);

    assertEquals(whole(2), sent.toString(StandardCharsets.UTF_8));
  }

  private static final class CloseablePages implements JsonStream, AutoCloseable {
    private final Pages delegate;
    private final AtomicInteger closeCount;
    private final boolean failOnSecondPage;
    private int calls;

    CloseablePages(
        int pages, AtomicInteger closeCount, boolean failOnSecondPage, ByteArrayOutputStream sent) {
      this.delegate = new Pages(pages, new ArrayList<>(), sent);
      this.closeCount = closeCount;
      this.failOnSecondPage = failOnSecondPage;
    }

    @Override
    public boolean writeNext(JsonGenerator generator) throws IOException {
      if (failOnSecondPage && calls++ == 1) {
        throw new IOException("simulated mid-stream failure");
      }
      return delegate.writeNext(generator);
    }

    @Override
    public void close() {
      closeCount.incrementAndGet();
    }
  }

  @Test
  void closingPartialPulledStreamClosesUnderlyingAutoCloseableStreamImmediately()
      throws IOException {
    AtomicInteger closeCount = new AtomicInteger();
    ByteArrayOutputStream sent = new ByteArrayOutputStream();
    StreamedJson answer =
        StreamedJson.of("partial", new CloseablePages(3, closeCount, false, sent));

    InputStream body = answer.open();
    assertTrue(body.read() >= 0);
    assertEquals(0, closeCount.get(), "stream must remain open while reader is still pulling");
    body.close();
    assertEquals(1, closeCount.get(), "closing partial InputStream must close JsonStream at once");
    body.close();
    assertEquals(1, closeCount.get(), "repeated close must remain idempotent");
  }

  @Test
  void completedAndFailedStreamsCloseUnderlyingAutoCloseableStreamOnce() throws IOException {
    AtomicInteger fullPullCloses = new AtomicInteger();
    try (InputStream body =
        StreamedJson.of(
                "full-pull",
                new CloseablePages(2, fullPullCloses, false, new ByteArrayOutputStream()))
            .open()) {
      body.readAllBytes();
      assertEquals(1, fullPullCloses.get(), "EOF must close JsonStream immediately");
    }
    assertEquals(
        1, fullPullCloses.get(), "try-with-resources close after EOF must not double-close");

    AtomicInteger writeToCloses = new AtomicInteger();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    StreamedJson.of("writeTo", new CloseablePages(2, writeToCloses, false, out)).writeTo(out);
    assertEquals(1, writeToCloses.get());

    AtomicInteger writeToFailCloses = new AtomicInteger();
    assertThrows(
        IOException.class,
        () ->
            StreamedJson.of(
                    "writeTo-fail",
                    new CloseablePages(2, writeToFailCloses, true, new ByteArrayOutputStream()))
                .writeTo(new ByteArrayOutputStream()));
    assertEquals(1, writeToFailCloses.get());

    AtomicInteger pullFailCloses = new AtomicInteger();
    try (InputStream body =
        StreamedJson.of(
                "pull-fail",
                new CloseablePages(2, pullFailCloses, true, new ByteArrayOutputStream()))
            .open()) {
      assertThrows(IOException.class, body::readAllBytes);
      assertEquals(1, pullFailCloses.get());
    }
    assertEquals(1, pullFailCloses.get());
  }
}
