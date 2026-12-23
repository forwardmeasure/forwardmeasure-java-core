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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.platform.server.jaxrs.JsonReadLimits;
import io.quarkus.jackson.ObjectMapperCustomizer;
import jakarta.inject.Singleton;

/**
 * Gives Quarkus's one object mapper, the one Quarkus REST binds every request body with (and its
 * REST clients read answers with), the platform's read constraints ({@link JsonReadLimits}):
 * strings and names of any length, where Jackson's own refuse a string over 20,000,000 characters.
 * A service's own customizers still apply; none sets read constraints.
 */
@Singleton
public class QuarkusJsonReadLimits implements ObjectMapperCustomizer {
  @Override
  public void customize(ObjectMapper mapper) {
    JsonReadLimits.applyTo(mapper);
  }
}
