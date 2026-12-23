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
package com.forwardmeasure.platform.anthropic;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.platform.anthropic.model.TextBlockParam;
import java.io.Serializable;
import java.util.List;
import java.util.Objects;

/** The two JSON representations accepted by Anthropic for system prompts and message content. */
public sealed interface TextOrBlocks extends Serializable {

  record Text(@JsonValue String value) implements TextOrBlocks {
    public Text {
      Objects.requireNonNull(value);
    }
  }

  record Blocks(@JsonValue List<TextBlockParam> values) implements TextOrBlocks {
    private static final ObjectMapper MAPPER = com.forwardmeasure.platform.api.JsonTrees.mapper();

    public Blocks {
      values = List.copyOf(values);
    }
  }

  /** Jackson delegates both JSON token shapes to this factory. */
  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  static TextOrBlocks fromJson(JsonNode value) {
    if (value.isTextual()) return new Text(value.textValue());
    if (value.isArray())
      return new Blocks(
          Blocks.MAPPER.convertValue(value, new TypeReference<List<TextBlockParam>>() {}));
    throw new IllegalArgumentException("Anthropic content must be text or an array of text blocks");
  }
}
