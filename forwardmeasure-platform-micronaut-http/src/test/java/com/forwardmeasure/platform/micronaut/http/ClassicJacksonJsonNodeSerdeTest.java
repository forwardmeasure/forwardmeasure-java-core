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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.forwardmeasure.platform.api.JsonTrees;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.support.util.JsonNodeDecoder;
import io.micronaut.serde.support.util.JsonNodeEncoder;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Actual Micronaut encoders/decoders preserve classic Jackson trees and numeric precision. */
class ClassicJacksonJsonNodeSerdeTest {
  private static final Argument<JsonNode> TYPE = Argument.of(JsonNode.class);
  private final ClassicJacksonJsonNodeSerde serde = new ClassicJacksonJsonNodeSerde();

  @Test
  void nestedObjectsArraysUnicodeAndNullsRoundTrip() throws Exception {
    JsonNode value =
        JsonTrees.mapper()
            .readTree(
                """
                {"text":"雪 café","true":true,"false":false,"null":null,
                 "array":[1,"value",{},[],null],"empty":{}}
                """);
    assertEquals(value, decode(encode(value)));
  }

  @Test
  void everyClassicNumericRepresentationPreservesItsValue() throws Exception {
    var factory = JsonNodeFactory.instance;
    List<JsonNode> values =
        List.of(
            factory.numberNode(7),
            factory.numberNode(2147483648L),
            factory.numberNode((short) 12),
            factory.numberNode(1.25f),
            factory.numberNode(0.125d),
            factory.numberNode(new BigInteger("9".repeat(80))),
            factory.numberNode(new BigDecimal("1234567890.12345678901234567890123456789")));
    for (JsonNode value : values) {
      JsonNode decoded = decode(encode(value));
      assertTrue(decoded.isNumber());
      assertEquals(0, value.decimalValue().compareTo(decoded.decimalValue()), value.toString());
    }
  }

  @Test
  void everyMicronautNumberTypeCanBeReadWithoutNarrowing() throws Exception {
    for (Number value :
        List.<Number>of(
            (byte) 3,
            (short) 12,
            7,
            2147483648L,
            1.25f,
            0.125d,
            new BigInteger("9".repeat(80)),
            new BigDecimal("1234567890.12345678901234567890123456789"))) {
      var tree = io.micronaut.json.tree.JsonNode.createNumberNodeImpl(value);
      var decoded = decode(tree);
      assertTrue(decoded.isNumber());
      assertEquals(0, new BigDecimal(value.toString()).compareTo(decoded.decimalValue()));
    }
  }

  /** A whole number is the node Jackson reads from the same JSON text, whatever Micronaut gave. */
  @Test
  void aWholeNumberIsTheNodeJacksonReadsFromTheSameText() throws Exception {
    var jackson = JsonTrees.mapper();
    for (Number value :
        List.<Number>of(
            (byte) 3,
            (short) 12,
            7,
            7L,
            -2147483648L,
            2147483648L,
            Long.MIN_VALUE,
            BigInteger.TEN,
            new BigInteger("9".repeat(80)))) {
      var decoded = decode(io.micronaut.json.tree.JsonNode.createNumberNodeImpl(value));
      assertEquals(jackson.readTree(value.toString()), decoded, value.toString());
    }
  }

  @Test
  void missingValuesBecomeJsonNullAndBinaryValuesRetainTheirBase64Text() throws Exception {
    var factory = JsonNodeFactory.instance;
    assertTrue(decode(encode(factory.nullNode())).isNull());
    assertTrue(decode(encode(factory.missingNode())).isNull());
    assertEquals("AQID", decode(encode(factory.binaryNode(new byte[] {1, 2, 3}))).textValue());
  }

  private io.micronaut.json.tree.JsonNode encode(JsonNode value) throws Exception {
    var encoder = JsonNodeEncoder.create();
    serde.serialize(encoder, null, TYPE, value);
    return encoder.getCompletedValue();
  }

  private JsonNode decode(io.micronaut.json.tree.JsonNode value) throws Exception {
    return serde.deserialize(
        JsonNodeDecoder.create(value, LimitingStream.DEFAULT_LIMITS), null, TYPE);
  }
}
