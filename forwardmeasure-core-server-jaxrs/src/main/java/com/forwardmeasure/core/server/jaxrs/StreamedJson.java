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

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.forwardmeasure.core.api.JsonTrees;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An answer body written as a stream ({@link JsonStream}): memory holds one piece, never the whole
 * answer. Each framework writes it with its own streaming: Quarkus and Jersey through {@link
 * StreamedJsonWriter} straight to the response's output stream, Micronaut from {@link #open()},
 * which writes the next piece only when the server asks for more bytes.
 *
 * <p>Every piece is written with one mapper, {@link #mapper()}, configured as Quarkus's and Spring
 * Boot's server mappers are (Java time as ISO-8601 text, {@code Optional} support, every property
 * written), so an element streamed is byte for byte what the framework writes for the same
 * generated model. A failure while writing is logged with how much was written, and the answer is
 * cut short (its JSON left open, so no client can take it for a whole answer); it is never closed
 * as if it were complete.
 *
 * <p>Written once: a second write is refused.
 */
public final class StreamedJson {
  private static final Logger LOG = LoggerFactory.getLogger(StreamedJson.class);

  private static final ObjectMapper MAPPER =
      JsonTrees.builder()
          .addModule(new Jdk8Module())
          .addModule(new JavaTimeModule())
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
          .disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET)
          .disable(JsonGenerator.Feature.AUTO_CLOSE_JSON_CONTENT)
          .build();

  private final String description;
  private final JsonStream stream;
  private final AtomicBoolean used = new AtomicBoolean();
  private final AtomicBoolean streamClosed = new AtomicBoolean();

  private StreamedJson(String description, JsonStream stream) {
    this.description = Objects.requireNonNull(description, "description");
    this.stream = Objects.requireNonNull(stream, "stream");
  }

  /**
   * An answer {@code stream} writes; {@code description} names it in the log when writing it fails
   * (for example the operation and its correlation id).
   */
  public static StreamedJson of(String description, JsonStream stream) {
    return new StreamedJson(description, stream);
  }

  /** The mapper every piece is written with (the generator's codec). */
  public static ObjectMapper mapper() {
    return MAPPER;
  }

  /** Writes the whole answer to {@code output}, piece by piece, flushing after each. */
  public void writeTo(OutputStream output) throws IOException {
    Objects.requireNonNull(output, "output");
    claim();
    Counting counted = new Counting(output);
    try {
      JsonGenerator generator = MAPPER.createGenerator(counted);
      boolean more;
      do {
        more = stream.writeNext(generator);
        generator.flush();
      } while (more);
      complete(generator);
      generator.close();
    } catch (IOException | RuntimeException | Error failure) {
      LOG.error(
          "The answer {} was cut short after {} bytes: writing it failed",
          description,
          counted.count,
          failure);
      throw failure;
    } finally {
      closeStream();
    }
  }

  /**
   * The answer as a stream that writes its next piece only when its reader has taken everything
   * written so far: memory holds one piece.
   */
  public InputStream open() {
    claim();
    return new Pulled();
  }

  private void claim() {
    if (!used.compareAndSet(false, true)) {
      throw new IllegalStateException("The answer " + description + " was already written");
    }
  }

  private void closeStream() {
    if (streamClosed.compareAndSet(false, true) && stream instanceof AutoCloseable closeable) {
      try {
        closeable.close();
      } catch (Exception failure) {
        LOG.warn("Closing streamed answer {} failed", description, failure);
      }
    }
  }

  private void complete(JsonGenerator generator) {
    if (!generator.getOutputContext().inRoot()) {
      throw new IllegalStateException(
          "The answer " + description + " ended with its JSON document still open");
    }
  }

  /** Counts what reaches the response, for the log line of an answer cut short. */
  private static final class Counting extends OutputStream {
    private final OutputStream delegate;
    private long count;

    Counting(OutputStream delegate) {
      this.delegate = delegate;
    }

    @Override
    public void write(int value) throws IOException {
      delegate.write(value);
      count++;
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
      delegate.write(bytes, offset, length);
      count += length;
    }

    @Override
    public void flush() throws IOException {
      delegate.flush();
    }

    @Override
    public void close() {
      // The container closes the response; a piece's generator never does.
    }
  }

  /** One piece's bytes at a time, written when the reader has taken the previous piece. */
  private final class Pulled extends InputStream {
    private final Piece piece = new Piece();
    private final JsonGenerator generator;
    private int position;
    private boolean more = true;
    private boolean closed;
    private long served;

    Pulled() {
      try {
        generator = MAPPER.createGenerator(piece);
      } catch (IOException impossible) {
        throw new IllegalStateException("A generator over memory could not be created", impossible);
      }
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      int read = read(one, 0, 1);
      return read < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
      Objects.checkFromIndexSize(offset, length, target.length);
      if (closed) throw new IOException("The answer " + description + " was closed");
      if (length == 0) return 0;
      while (position == piece.size()) {
        if (!more) return -1;
        piece.reset();
        position = 0;
        try {
          more = stream.writeNext(generator);
          generator.flush();
          if (!more) {
            complete(generator);
            closeStream();
          }
        } catch (IOException | RuntimeException | Error failure) {
          more = false;
          closeStream();
          LOG.error(
              "The answer {} was cut short after {} bytes: writing it failed",
              description,
              served,
              failure);
          throw failure;
        }
      }
      int count = Math.min(length, piece.size() - position);
      System.arraycopy(piece.bytes(), position, target, offset, count);
      position += count;
      served += count;
      return count;
    }

    @Override
    public int available() {
      return piece.size() - position;
    }

    @Override
    public void close() {
      closed = true;
      more = false;
      piece.reset();
      closeStream();
    }
  }

  /** The bytes of the piece being served. */
  private static final class Piece extends ByteArrayOutputStream {
    byte[] bytes() {
      return buf;
    }

    @Override
    public synchronized String toString() {
      return new String(Arrays.copyOf(buf, count), java.nio.charset.StandardCharsets.UTF_8);
    }
  }
}
