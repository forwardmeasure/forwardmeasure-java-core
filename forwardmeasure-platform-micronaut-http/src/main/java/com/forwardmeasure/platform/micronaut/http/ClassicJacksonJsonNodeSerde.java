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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

/**
 * Reads and writes classic Jackson's {@code JsonNode} for every Micronaut service: Micronaut Serde
 * works on its own tree and has no support for {@code com.fasterxml.jackson.databind.JsonNode}, so
 * a generated model with a member that is a JSON tree could be neither bound nor answered ("No bean
 * introspection available for type JsonNode"). One bean here serves every service that has this
 * module on its class path.
 *
 * <p>A JSON null given to such a member leaves it absent: Micronaut Serde does not call a
 * deserializer for a null unless it asks to, and this one does not.
 */
@Singleton
public final class ClassicJacksonJsonNodeSerde
    implements Serializer<JsonNode>, Deserializer<JsonNode> {

  @Override
  public JsonNode deserialize(
      Decoder decoder, Deserializer.DecoderContext context, Argument<? super JsonNode> type)
      throws IOException {
    return toClassicNode(JsonNodeFactory.instance, decoder.decodeNode());
  }

  @Override
  public void serialize(
      Encoder encoder,
      Serializer.EncoderContext context,
      Argument<? extends JsonNode> type,
      JsonNode value)
      throws IOException {
    writeNode(encoder, value);
  }

  private static JsonNode toClassicNode(
      JsonNodeFactory factory, io.micronaut.json.tree.JsonNode node) {
    if (node.isArray()) {
      var array = factory.arrayNode(node.size());
      for (io.micronaut.json.tree.JsonNode element : node.values()) {
        array.add(toClassicNode(factory, element));
      }
      return array;
    }
    if (node.isObject()) {
      var object = factory.objectNode();
      for (Map.Entry<String, io.micronaut.json.tree.JsonNode> entry : node.entries()) {
        object.set(entry.getKey(), toClassicNode(factory, entry.getValue()));
      }
      return object;
    }
    if (node.isNull()) {
      return factory.nullNode();
    }
    if (node.isBoolean()) {
      return factory.booleanNode(node.getBooleanValue());
    }
    if (node.isString()) {
      return factory.textNode(node.getStringValue());
    }
    Number number = node.getNumberValue();
    return switch (number) {
      case Integer intValue -> whole(factory, BigInteger.valueOf(intValue));
      case Long longValue -> whole(factory, BigInteger.valueOf(longValue));
      case Short shortValue -> whole(factory, BigInteger.valueOf(shortValue));
      case Byte byteValue -> whole(factory, BigInteger.valueOf(byteValue));
      case BigInteger bigIntegerValue -> whole(factory, bigIntegerValue);
      case Float floatValue -> factory.numberNode(floatValue);
      case BigDecimal bigDecimalValue -> factory.numberNode(bigDecimalValue);
      default -> factory.numberNode(number.doubleValue());
    };
  }

  /**
   * A whole number as Jackson reads it from JSON text: an int when it fits, else a long, else a big
   * integer. Micronaut's decoder gives a long for a small number; Jackson's trees of the same JSON
   * would otherwise differ from these (an IntNode never equals a LongNode).
   */
  private static JsonNode whole(JsonNodeFactory factory, BigInteger value) {
    if (value.bitLength() < Integer.SIZE) {
      return factory.numberNode(value.intValue());
    }
    if (value.bitLength() < Long.SIZE) {
      return factory.numberNode(value.longValue());
    }
    return factory.numberNode(value);
  }

  private static void writeNode(Encoder encoder, JsonNode node) throws IOException {
    switch (node.getNodeType()) {
      case ARRAY -> {
        Encoder arrayEncoder = encoder.encodeArray(Argument.of(Object.class));
        for (JsonNode element : node) {
          writeNode(arrayEncoder, element);
        }
        arrayEncoder.finishStructure();
      }
      case OBJECT -> {
        Encoder objectEncoder = encoder.encodeObject(Argument.of(Object.class));
        for (Map.Entry<String, JsonNode> field : node.properties()) {
          objectEncoder.encodeKey(field.getKey());
          writeNode(objectEncoder, field.getValue());
        }
        objectEncoder.finishStructure();
      }
      case NULL, MISSING -> encoder.encodeNull();
      case BOOLEAN -> encoder.encodeBoolean(node.booleanValue());
      case STRING -> encoder.encodeString(node.textValue());
      case NUMBER -> writeNumber(encoder, node);
      default -> encoder.encodeString(node.asText());
    }
  }

  private static void writeNumber(Encoder encoder, JsonNode node) throws IOException {
    if (node.isInt()) {
      encoder.encodeInt(node.intValue());
    } else if (node.isLong()) {
      encoder.encodeLong(node.longValue());
    } else if (node.isFloat()) {
      encoder.encodeFloat(node.floatValue());
    } else if (node.isDouble()) {
      encoder.encodeDouble(node.doubleValue());
    } else if (node.isBigInteger()) {
      encoder.encodeBigInteger(node.bigIntegerValue());
    } else {
      encoder.encodeBigDecimal(node.decimalValue());
    }
  }
}
