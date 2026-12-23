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

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.platform.api.JsonReadPolicy;

/**
 * The request parser accepts text up to Java's string representation and imposes no document or
 * token count limit.
 */
public final class JsonReadLimits {
  private static final StreamReadConstraints CONSTRAINTS =
      StreamReadConstraints.builder()
          .maxStringLength(Integer.MAX_VALUE)
          .maxNameLength(Integer.MAX_VALUE)
          .maxDocumentLength(-1L)
          .maxTokenCount(-1L)
          .maxNestingDepth(JsonReadPolicy.MAX_NESTING_DEPTH)
          .maxNumberLength(JsonReadPolicy.MAX_NUMBER_LENGTH)
          .build();

  private JsonReadLimits() {}

  public static JsonFactory factory() {
    return JsonFactory.builder().streamReadConstraints(CONSTRAINTS).build();
  }

  /** Keep the mapper's modules and model settings when applying the HTTP read policy. */
  public static void applyTo(ObjectMapper mapper) {
    JsonFactory factory = mapper.getFactory();
    if (factory.streamReadConstraints() != CONSTRAINTS)
      factory.setStreamReadConstraints(CONSTRAINTS);
  }

  static StreamConstraintsException refusal(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof StreamConstraintsException refused) return refused;
      if (cause.getCause() == cause) break;
    }
    return null;
  }
}
