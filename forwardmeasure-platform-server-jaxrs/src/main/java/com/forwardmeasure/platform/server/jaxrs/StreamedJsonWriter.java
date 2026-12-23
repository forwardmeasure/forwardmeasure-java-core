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
package com.forwardmeasure.platform.server.jaxrs;

import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.ext.MessageBodyWriter;
import jakarta.ws.rs.ext.Provider;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;

/**
 * Writes a {@link StreamedJson} answer straight to the response's output stream, piece by piece
 * (Quarkus REST and Jersey stream what a writer writes; neither holds the whole answer). Quarkus
 * finds it through this module's index; Spring's Jersey through {@link RequestProblemsFeature}.
 * Micronaut writes the same answer with its own streaming body (forwardmeasure-platform-micronaut-
 * http), since its JAX-RS bridge holds a writer's whole output before sending it.
 */
@Provider
@Produces({MediaType.APPLICATION_JSON, "application/*+json"})
public final class StreamedJsonWriter implements MessageBodyWriter<StreamedJson> {

  @Override
  public boolean isWriteable(
      Class<?> type, Type genericType, Annotation[] annotations, MediaType mediaType) {
    return StreamedJson.class.isAssignableFrom(type);
  }

  @Override
  public long getSize(
      StreamedJson answer,
      Class<?> type,
      Type genericType,
      Annotation[] annotations,
      MediaType mediaType) {
    return -1;
  }

  @Override
  public void writeTo(
      StreamedJson answer,
      Class<?> type,
      Type genericType,
      Annotation[] annotations,
      MediaType mediaType,
      MultivaluedMap<String, Object> headers,
      OutputStream output)
      throws IOException {
    answer.writeTo(output);
  }
}
