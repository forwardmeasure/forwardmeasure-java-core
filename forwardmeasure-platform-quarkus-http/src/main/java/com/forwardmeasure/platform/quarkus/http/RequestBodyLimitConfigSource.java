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
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * Gives Quarkus's body limits the platform's one value ({@link RequestBodyLimit}), so no service
 * sets them: {@code quarkus.http.limits.max-body-size} (Quarkus's own default 10,240 KiB) and
 * {@code max-form-attribute-size}, the largest form field it reads (2,048 bytes; a multipart
 * upload's metadata field is one), which the body limit already bounds. Its ordinal is below a
 * service's application.yaml and the environment, which a service should not use for this; a
 * retired per-service setting, or a value that is not a positive number, stops the service at
 * start. A service whose deployment declares it streams its request bodies ({@link
 * RequestBodyLimit#STREAMS_DECLARATION}) has no body limit ({@link RequestBodyLimit#UNLIMITED}),
 * and the platform setting stops it at start. The form field limit is Vert.x's {@code int}, so it
 * is at most 2,147,483,647 bytes, whatever the body limit.
 */
public class RequestBodyLimitConfigSource implements ConfigSource {
  /** Below application.yaml (255), application.properties (250) and the environment (300). */
  static final int ORDINAL = 100;

  private final UnaryOperator<String> environment;
  private final boolean streams;

  public RequestBodyLimitConfigSource() {
    this(System::getenv, RequestBodyLimit.streamsBodies(RequestBodyLimit.loader()));
  }

  RequestBodyLimitConfigSource(UnaryOperator<String> environment) {
    this(environment, false);
  }

  RequestBodyLimitConfigSource(UnaryOperator<String> environment, boolean streams) {
    this.environment = Objects.requireNonNull(environment, "environment");
    this.streams = streams;
  }

  /** The largest form field Quarkus reads. */
  static final String QUARKUS_FORM_ATTRIBUTE_LIMIT = "quarkus.http.limits.max-form-attribute-size";

  private static final Set<String> NAMES =
      Set.of(QuarkusRequestBodyLimit.QUARKUS_LIMIT, QUARKUS_FORM_ATTRIBUTE_LIMIT);

  @Override
  public Set<String> getPropertyNames() {
    return NAMES;
  }

  @Override
  public Map<String, String> getProperties() {
    return Map.of(
        QuarkusRequestBodyLimit.QUARKUS_LIMIT,
        getValue(QuarkusRequestBodyLimit.QUARKUS_LIMIT),
        QUARKUS_FORM_ATTRIBUTE_LIMIT,
        getValue(QUARKUS_FORM_ATTRIBUTE_LIMIT));
  }

  @Override
  public String getValue(String propertyName) {
    if (!NAMES.contains(propertyName)) return null;
    long limit = RequestBodyLimit.configured(environment, streams);
    return Long.toString(
        QUARKUS_FORM_ATTRIBUTE_LIMIT.equals(propertyName)
            ? Math.min(limit, Integer.MAX_VALUE)
            : limit);
  }

  @Override
  public int getOrdinal() {
    return ORDINAL;
  }

  @Override
  public String getName() {
    return "forwardmeasure-request-body-limit";
  }
}
