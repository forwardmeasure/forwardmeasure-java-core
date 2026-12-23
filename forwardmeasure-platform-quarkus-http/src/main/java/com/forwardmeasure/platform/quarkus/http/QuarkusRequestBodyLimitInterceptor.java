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
package com.forwardmeasure.platform.quarkus.http;

import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import io.quarkus.runtime.configuration.MemorySize;
import jakarta.ws.rs.ConstrainedTo;
import jakarta.ws.rs.RuntimeType;
import jakarta.ws.rs.ext.Provider;
import jakarta.ws.rs.ext.ReaderInterceptor;
import jakarta.ws.rs.ext.ReaderInterceptorContext;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Counts a request body sent without a declared length as Quarkus REST reads it, and raises {@link
 * RequestBodyLimit.BodyTooLargeException} once it passes the limit, so the platform's JAX-RS
 * problem mapper answers the typed 413 problem ({@link QuarkusRequestBodyLimit} takes Quarkus's
 * own, untyped, check off such a request). It counts every body Quarkus REST binds, also one it
 * read whole into its input buffer on the event loop for a non-blocking method, which Quarkus's own
 * check (in its body stream only) never refused. A declared length was checked before anything read
 * the body; a service that streams its request bodies has no limit, and its bodies are not counted.
 * Server only: a REST client in the same service reads its answers uncounted.
 */
@Provider
@ConstrainedTo(RuntimeType.SERVER)
public class QuarkusRequestBodyLimitInterceptor implements ReaderInterceptor {
  private volatile Long limit;

  @Override
  public Object aroundReadFrom(ReaderInterceptorContext context) throws IOException {
    long bytes = limit();
    if (bytes != RequestBodyLimit.UNLIMITED
        && context.getHeaders().getFirst("Content-Length") == null) {
      context.setInputStream(new Counted(context.getInputStream(), bytes));
    }
    return context.proceed();
  }

  /** The limit Quarkus is given ({@link RequestBodyLimitConfigSource}), read once. */
  private long limit() {
    Long known = limit;
    if (known == null) {
      known =
          ConfigProvider.getConfig()
              .getOptionalValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT, MemorySize.class)
              .map(MemorySize::asLongValue)
              .orElseGet(RequestBodyLimit::fromEnvironment);
      limit = known;
    }
    return known;
  }

  /** A body that may not pass {@code limit} bytes. */
  static final class Counted extends FilterInputStream {
    private final long limit;
    private long read;

    Counted(InputStream body, long limit) {
      super(body);
      this.limit = limit;
    }

    private void counted(long bytes) throws RequestBodyLimit.BodyTooLargeException {
      if (bytes <= 0) return;
      read += bytes;
      if (read > limit) throw new RequestBodyLimit.BodyTooLargeException(limit);
    }

    @Override
    public int read() throws IOException {
      int value = super.read();
      if (value >= 0) counted(1);
      return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int count = super.read(buffer, offset, length);
      counted(count);
      return count;
    }

    @Override
    public long skip(long bytes) throws IOException {
      long skipped = super.skip(bytes);
      counted(skipped);
      return skipped;
    }

    @Override
    public boolean markSupported() {
      return false;
    }
  }
}
