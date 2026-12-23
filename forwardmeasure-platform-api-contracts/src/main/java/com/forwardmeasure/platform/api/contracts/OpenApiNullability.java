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
package com.forwardmeasure.platform.api.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The platform's rule for null in its own OpenAPI documents and workflow contracts (2026-11-12): a
 * payload may leave an optional property out or send it as null, and must send every required
 * property with a value. So every optional property's schema accepts null, written the OpenAPI 3.1
 * way ({@code type: [T, 'null']}, a {@code null} enum value, or an {@code anyOf} branch {@code
 * {type: 'null'}}), no required property's does, and no schema uses OpenAPI 3.0's {@code nullable}
 * keyword, which 3.1 ignores. A schema's conditions ({@code if}, {@code not}, {@code contains},
 * {@code propertyNames}) test data rather than describe it, and are not held to the rule.
 *
 * <p>A PATCH request body is a JSON Merge Patch (RFC 7396): a property it names as null clears that
 * value, a property it leaves out stays as it is. Java's generated models tell the two apart for
 * every optional nullable property ({@code has<Property>()}, from the shared templates), so a PATCH
 * body needs no mark.
 *
 * <p>Each product's specification tests check their documents with {@link #violations}; documents
 * describing another vendor's API (OpenAI's, Anthropic's, Docling's) are never checked: they say
 * what that vendor sends.
 */
public final class OpenApiNullability {
  private static final List<String> SCHEMA_LISTS =
      List.of("allOf", "anyOf", "oneOf", "prefixItems");
  private static final List<String> SCHEMA_ONE =
      List.of("items", "additionalProperties", "then", "else");

  private OpenApiNullability() {}

  /**
   * Every place {@code document} breaks the rule, as {@code <location>: <what>}; empty when it
   * keeps it. {@code document} is an OpenAPI 3.1 document or a JSON Schema workflow contract (its
   * schemas under {@code $defs}).
   */
  public static List<String> violations(JsonNode document) {
    List<String> found = new ArrayList<>();
    if (document.has("openapi")) {
      String version = document.path("openapi").asText();
      if (!version.startsWith("3.1.")) found.add("#: openapi " + version + " is not 3.1");
      document
          .path("components")
          .path("schemas")
          .properties()
          .forEach(e -> schema(e.getValue(), "#/components/schemas/" + e.getKey(), found));
      document
          .path("paths")
          .properties()
          .forEach(
              path ->
                  path.getValue()
                      .properties()
                      .forEach(
                          op -> {
                            String at = path.getKey() + " " + op.getKey();
                            content(op.getValue().path("requestBody").path("content"), at, found);
                            op.getValue()
                                .path("responses")
                                .properties()
                                .forEach(
                                    r ->
                                        content(
                                            r.getValue().path("content"),
                                            at + " " + r.getKey(),
                                            found));
                          }));
    } else {
      document
          .path("$defs")
          .properties()
          .forEach(e -> schema(e.getValue(), "#/$defs/" + e.getKey(), found));
      schema(document, "#", found);
    }
    return found;
  }

  /**
   * An optional list or map that says {@code default: []} or {@code default: {}} reads as empty
   * when absent, so a client never meets a null. openapi-generator gives a nullable map no empty
   * initializer even then, so such a member is declared non-nullable and is the one optional member
   * allowed to refuse null.
   */
  private static boolean emptyContainerDefault(JsonNode value) {
    JsonNode d = value.path("default");
    return (d.isArray() || d.isObject()) && d.isEmpty();
  }

  private static void content(JsonNode content, String at, List<String> found) {
    content
        .properties()
        .forEach(m -> schema(m.getValue().path("schema"), at + " " + m.getKey(), found));
  }

  private static void schema(JsonNode s, String at, List<String> found) {
    if (!s.isObject()) return;
    if (s.has("nullable")) found.add(at + ": OpenAPI 3.0's nullable, which 3.1 ignores");
    JsonNode properties = s.path("properties");
    if (properties.isObject()) {
      Set<String> required = new HashSet<>();
      s.path("required").forEach(r -> required.add(r.asText()));
      for (Map.Entry<String, JsonNode> p : properties.properties()) {
        String where = at + "/" + p.getKey();
        JsonNode value = p.getValue();
        if (value.isObject()) {
          boolean nullable = acceptsNull(value);
          if (required.contains(p.getKey()) && nullable && constrained(value))
            found.add(where + ": required, so never null, but its schema accepts null");
          if (!required.contains(p.getKey()) && !nullable && !emptyContainerDefault(value))
            found.add(where + ": optional, so it may be null, but its schema refuses null");
        }
        schema(value, where, found);
      }
    }
    for (String k : SCHEMA_LISTS) {
      JsonNode list = s.path(k);
      for (int i = 0; i < list.size(); i++) schema(list.get(i), at + "/" + k + "/" + i, found);
    }
    for (String k : SCHEMA_ONE) schema(s.path(k), at + "/" + k, found);
  }

  /** Whether a property's schema accepts null, read structurally. */
  static boolean acceptsNull(JsonNode s) {
    if (!s.isObject()) return true;
    JsonNode type = s.path("type");
    if (isNullType(type)) {
      JsonNode values = s.path("enum");
      if (!values.isArray()) return true;
      for (JsonNode v : values) if (v.isNull()) return true;
      return false;
    }
    for (String k : List.of("anyOf", "oneOf"))
      for (JsonNode branch : s.path(k))
        if (branch.isObject() && isNullType(branch.path("type"))) return true;
    return !constrained(s);
  }

  private static boolean constrained(JsonNode s) {
    for (String k : List.of("type", "$ref", "enum", "const", "allOf", "anyOf", "oneOf", "not"))
      if (s.has(k)) return true;
    return false;
  }

  private static boolean isNullType(JsonNode type) {
    if (type.isTextual()) return type.asText().equals("null");
    for (JsonNode t : type) if (t.asText().equals("null")) return true;
    return false;
  }
}
