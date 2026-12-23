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

import com.forwardmeasure.platform.server.jaxrs.StreamedJson;
import io.micronaut.core.annotation.Order;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.MutableHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.body.ByteBodyFactory;
import io.micronaut.http.body.CloseableByteBody;
import io.micronaut.http.body.ResponseBodyWriter;
import io.micronaut.http.body.stream.InputStreamByteBody;
import io.micronaut.http.codec.CodecException;
import io.micronaut.scheduling.TaskExecutors;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;

/**
 * Micronaut's streaming of a {@link StreamedJson} answer: the body is the answer's {@link
 * StreamedJson#open() pulled stream}, read on the blocking executor as the connection takes bytes,
 * so the next piece (the next page read from a store) is written only after the previous one has
 * gone. Micronaut's JAX-RS bridge would hold a writer's whole output in one buffer before sending
 * it, and its JSON writers would serialise the answer as a bean, so this writer comes first.
 */
@Singleton
@Order(-200)
@Produces({MediaType.APPLICATION_JSON})
public class MicronautStreamedJsonWriter implements ResponseBodyWriter<StreamedJson> {
  private final Executor blocking;

  @Inject
  public MicronautStreamedJsonWriter(@Named(TaskExecutors.BLOCKING) ExecutorService blocking) {
    this((Executor) blocking);
  }

  MicronautStreamedJsonWriter(Executor blocking) {
    this.blocking = Objects.requireNonNull(blocking, "blocking");
  }

  @Override
  public boolean isWriteable(Argument<StreamedJson> type, MediaType mediaType) {
    return StreamedJson.class.isAssignableFrom(type.getType());
  }

  @Override
  public CloseableByteBody writePiece(
      ByteBodyFactory bodies,
      HttpRequest<?> request,
      HttpResponse<?> response,
      Argument<StreamedJson> type,
      MediaType mediaType,
      StreamedJson answer)
      throws CodecException {
    return InputStreamByteBody.create(answer.open(), OptionalLong.empty(), blocking, bodies);
  }

  @Override
  public void writeTo(
      Argument<StreamedJson> type,
      MediaType mediaType,
      StreamedJson answer,
      MutableHeaders headers,
      OutputStream output)
      throws CodecException {
    try {
      answer.writeTo(output);
    } catch (IOException failure) {
      throw new CodecException("The streamed answer could not be written", failure);
    }
  }
}
