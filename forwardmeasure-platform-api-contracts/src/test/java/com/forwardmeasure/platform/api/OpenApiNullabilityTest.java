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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.platform.api.contracts.OpenApiNullability;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The platform's own OpenAPI documents keep the null rule: an optional property may be null, a
 * required one never. The model contracts describe OpenAI's and Anthropic's APIs as those vendors
 * publish them and are not held to it.
 */
class OpenApiNullabilityTest {
  private static final ObjectMapper JSON = JsonTrees.mapper();

  @ParameterizedTest
  @ValueSource(
      strings = {
        "problem-v1.json",
        "entity-kind-v1.json",
        "entity-profile-catalogue-v1.json",
        "extracted-evidence-v1.json",
        "agent-settings-v1.json",
        "matching-settings-v2.json",
        "model-profile-catalogue-v1.json"
      })
  void thePlatformsDocumentsKeepTheRule(String file) throws Exception {
    try (InputStream in =
        getClass().getResourceAsStream("/META-INF/forwardmeasure/openapi/" + file)) {
      assertEquals(List.of(), OpenApiNullability.violations(JSON.readTree(in)), file);
    }
  }

  @Test
  void eachBreakOfTheRuleIsNamed() throws Exception {
    JsonNode document =
        JSON.readTree(
            """
            {"openapi": "3.0.3", "components": {"schemas": {"Sample": {
              "type": "object", "required": ["id"],
              "properties": {
                "id": {"type": ["string", "null"]},
                "name": {"type": "string"},
                "kind": {"type": ["string", "null"], "enum": ["a", "b"]},
                "legacy": {"type": "string", "nullable": true},
                "owner": {"$ref": "#/components/schemas/Owner"},
                "note": {"type": ["string", "null"]},
                "tags": {"anyOf": [{"type": "null"}, {"type": "array"}]},
                "anything": {}
              },
              "if": {"properties": {"name": {"const": "x"}}}
            }}}}
            """);
    var found = OpenApiNullability.violations(document);
    assertTrue(found.contains("#: openapi 3.0.3 is not 3.1"), found.toString());
    assertTrue(
        found.contains(
            "#/components/schemas/Sample/id: required, so never null, but its schema accepts null"),
        found.toString());
    for (String refused : List.of("name", "kind", "owner", "legacy"))
      assertTrue(
          found.contains(
              "#/components/schemas/Sample/"
                  + refused
                  + ": optional, so it may be null, but its schema refuses null"),
          refused + " " + found);
    assertTrue(
        found.contains(
            "#/components/schemas/Sample/legacy: OpenAPI 3.0's nullable, which 3.1 ignores"),
        found.toString());
    // note, tags and anything accept null; the if condition is not data and is not checked.
    assertEquals(7, found.size(), found.toString());
  }

  @Test
  void anOptionalMapOrListThatDefaultsToEmptyMayRefuseNull() throws Exception {
    JsonNode document =
        JSON.readTree(
            """
            {"openapi": "3.1.0", "components": {"schemas": {"Sample": {"type": "object",
              "properties": {
                "options": {"type": "object", "additionalProperties": {"type": "string"},
                  "default": {}},
                "tags": {"type": "array", "items": {"type": "string"}, "default": []},
                "limit": {"type": "integer", "default": 5}}}}}}
            """);
    assertEquals(
        List.of(
            "#/components/schemas/Sample/limit: optional, so it may be null, but its schema refuses"
                + " null"),
        OpenApiNullability.violations(document));
  }

  @Test
  void aWorkflowContractsDefinitionsKeepTheRule() throws Exception {
    JsonNode contract =
        JSON.readTree(
            """
            {"$defs": {"input": {"type": "object", "required": ["id"],
              "properties": {"id": {"type": "string"}, "limit": {"type": "integer"}}}}}
            """);
    assertEquals(
        List.of("#/$defs/input/limit: optional, so it may be null, but its schema refuses null"),
        OpenApiNullability.violations(contract));
  }
}
