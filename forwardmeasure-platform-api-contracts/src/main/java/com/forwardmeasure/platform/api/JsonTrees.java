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
package com.forwardmeasure.platform.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.std.JsonNodeDeserializer;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.jsontype.TypeDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import java.io.IOException;

/**
 * How a mapper reads a model's member that is a JSON tree: a JSON null given to it leaves the
 * member absent (Java null), as a member that is not given at all. Jackson's own reader hands the
 * member its null node instead, which every "is it there" check would take for a value.
 *
 * <p>The rule is about the member only. A null inside a tree stays the null it is, and so does a
 * whole document read as a tree ({@code readTree}). Every mapper that reads a generated model
 * carries it: the servers' mappers, the generated clients' and each mapper main code builds for
 * itself ({@link #mapper}, {@link #builder}). {@link ContractJson} does not: it carries a value a
 * workflow's author wrote as the node it is, a null included.
 */
public final class JsonTrees {
  private static final String NAME = "forwardmeasure-json-trees";

  private JsonTrees() {}

  /**
   * The rule as a module, for a mapper that is built elsewhere. It also sets the platform's one
   * decimal rule on that mapper ({@link #exactDecimals}), so every mapper that carries the rule
   * reads a decimal the same way.
   */
  public static Module module() {
    return new SimpleModule(NAME) {
      private static final long serialVersionUID = 1L;

      @Override
      public void setupModule(SetupContext context) {
        super.setupModule(context);
        if (context.getOwner() instanceof ObjectMapper owner) {
          owner
              .enable(
                  com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
              .configure(
                  com.fasterxml.jackson.databind.cfg.JsonNodeFeature
                      .STRIP_TRAILING_BIGDECIMAL_ZEROES,
                  false);
        }
      }
    }.addDeserializer(JsonNode.class, new ReadTree());
  }

  /**
   * The platform's one decimal rule: a decimal is read exactly as written (a big decimal, its
   * trailing zeros kept), never as a binary double. Equality and digests compare numbers by value
   * ({@code ContractValues}, {@code CanonicalJson}), so the rule decides only what a service stores
   * and sends back.
   */
  public static <M extends ObjectMapper> M exactDecimals(M mapper) {
    mapper.enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    mapper.configure(
        com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES, false);
    return mapper;
  }

  /** As {@link #exactDecimals(ObjectMapper)}, for a mapper still being built. */
  public static <
          M extends ObjectMapper, B extends com.fasterxml.jackson.databind.cfg.MapperBuilder<M, B>>
      B exactDecimals(B builder) {
    return builder
        .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .disable(
            com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES);
  }

  /** {@code mapper} with the rule; registering it again changes nothing. */
  public static <M extends ObjectMapper> M applyTo(M mapper) {
    mapper.registerModule(module());
    return mapper;
  }

  /**
   * The whole JSON document {@code json} as a tree, each null in it the null it is.
   *
   * @throws IllegalArgumentException when {@code json} is not one JSON document
   */
  public static JsonNode read(byte[] json) {
    try {
      JsonNode tree = READER.readTree(java.util.Objects.requireNonNull(json, "json"));
      if (tree == null || tree.isMissingNode())
        throw new IllegalArgumentException("No JSON document");
      return tree;
    } catch (java.io.IOException failure) {
      throw new IllegalArgumentException("Not a JSON document: " + failure.getMessage(), failure);
    }
  }

  /** The JSON document {@code tree} as UTF-8 bytes: to store or send, never to digest. */
  public static byte[] bytes(JsonNode tree) {
    try {
      return READER.writeValueAsBytes(java.util.Objects.requireNonNull(tree, "tree"));
    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
      throw new IllegalArgumentException("Cannot write the JSON tree", failure);
    }
  }

  private static final ObjectMapper READER =
      mapper()
          .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  /** Jackson's own mapper with the rule and nothing else. */
  public static ObjectMapper mapper() {
    return applyTo(new ObjectMapper());
  }

  /** A builder of Jackson's own JSON mapper that starts with the rule. */
  public static JsonMapper.Builder builder() {
    return exactDecimals(JsonMapper.builder()).addModule(module());
  }

  private static final class ReadTree extends StdDeserializer<JsonNode> {
    private static final long serialVersionUID = 1L;

    ReadTree() {
      super(JsonNode.class);
    }

    @Override
    public JsonNode deserialize(JsonParser in, DeserializationContext context) throws IOException {
      return JsonNodeDeserializer.getDeserializer(JsonNode.class).deserialize(in, context);
    }

    @Override
    public Object deserializeWithType(
        JsonParser in, DeserializationContext context, TypeDeserializer type) throws IOException {
      return type.deserializeTypedFromAny(in, context);
    }

    @Override
    public JsonNode getNullValue(DeserializationContext context) {
      return null;
    }

    @Override
    public Object getAbsentValue(DeserializationContext context) {
      return null;
    }
  }
}
