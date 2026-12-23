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

import com.forwardmeasure.platform.anthropic.model.TextBlockParam;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.Serde;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;

/** The provider's string-or-array wire representation for Micronaut Serialization. */
@Singleton
final class TextOrBlocksSerde implements Serde<TextOrBlocks> {
  private static final Argument<List<TextBlockParam>> BLOCKS =
      Argument.listOf(TextBlockParam.class);
  private final Provider<ObjectMapper> mapper;

  TextOrBlocksSerde(Provider<ObjectMapper> mapper) {
    this.mapper = mapper;
  }

  @Override
  public void serialize(
      Encoder encoder,
      EncoderContext context,
      Argument<? extends TextOrBlocks> type,
      TextOrBlocks value)
      throws IOException {
    switch (value) {
      case TextOrBlocks.Text text -> encoder.encodeString(text.value());
      case TextOrBlocks.Blocks blocks ->
          context
              .findSerializer(BLOCKS)
              .createSpecific(context, BLOCKS)
              .serialize(encoder, context, BLOCKS, blocks.values());
    }
  }

  @Override
  public TextOrBlocks deserialize(
      Decoder decoder, DecoderContext context, Argument<? super TextOrBlocks> type)
      throws IOException {
    var node = decoder.decodeNode();
    if (node.isString()) return new TextOrBlocks.Text(node.getStringValue());
    if (node.isArray())
      return new TextOrBlocks.Blocks(mapper.get().readValueFromTree(node, BLOCKS));
    throw decoder.createDeserializationException(
        "Anthropic content must be text or an array of text blocks", null);
  }
}
