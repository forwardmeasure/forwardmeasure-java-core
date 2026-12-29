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

import com.forwardmeasure.core.outbound.OutboundFailure.Reason;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;

/**
 * A reply's body as it arrives, never held whole. Read to its end, the connection closes gently.
 * Closed before that, the connection is reset: the rest is neither read nor waited for.
 */
final class ReplyBody extends HttpEntityWrapper {
  private final InputStream stream;

  ReplyBody(HttpEntity arriving, Wire wire) throws IOException {
    super(arriving);
    this.stream = new Arriving(arriving, wire);
  }

  @Override
  public InputStream getContent() {
    return stream;
  }

  @Override
  public boolean isRepeatable() {
    return false;
  }

  @Override
  public void writeTo(OutputStream out) throws IOException {
    try (stream) {
      stream.transferTo(out);
    }
  }

  @Override
  public void close() throws IOException {
    stream.close();
  }

  private static final class Arriving extends InputStream {
    private final InputStream from;
    private final Wire wire;
    private final boolean chunked;
    private OutboundFailure failure;
    private boolean complete;
    private boolean closed;

    Arriving(HttpEntity arriving, Wire wire) throws IOException {
      this.from = arriving.getContent();
      this.chunked = arriving.isChunked();
      this.wire = wire;
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      Objects.checkFromIndexSize(offset, length, buffer.length);
      if (closed) throw new IOException("The reply's stream is closed");
      // The library answers "end" to the read after a failure.
      if (failure != null) throw failure;
      if (complete) return -1;
      if (length == 0) return 0;
      int count;
      try {
        count = from.read(buffer, offset, length);
      } catch (IOException | RuntimeException broken) {
        failure = wire.failure(Reason.REPLY_BROKEN, broken);
        throw failure;
      }
      // The last chunk ends with a line of its own, so its end comes before the connection's.
      if (count < 0 && chunked && wire.drained()) {
        failure = wire.failure(Reason.REPLY_BROKEN, null);
        throw failure;
      }
      if (count < 0) {
        complete = true;
        wire.finish();
      }
      return count;
    }

    @Override
    public void close() {
      if (closed) return;
      closed = true;
      if (!complete) wire.reset(Reason.CANCELLED);
    }
  }
}
