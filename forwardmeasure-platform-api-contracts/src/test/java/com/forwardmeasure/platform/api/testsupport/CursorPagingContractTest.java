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
package com.forwardmeasure.platform.api.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.platform.api.LinearYamlFactory;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class CursorPagingContractTest {

  private static final ObjectMapper YAML = LinearYamlFactory.mapper();

  private static final String COMMON =
      """
      openapi: 3.1.0
      info: {title: Common, version: '1'}
      paths: {}
      components:
        parameters:
          Cursor:
            name: cursor
            in: query
            schema: {type: string, minLength: 1, description: Opaque.}
        schemas:
          NextCursor: {type: [string, 'null'], minLength: 1}
          ThingPage:
            type: object
            properties:
              items: {type: array, items: {type: string}}
              next_cursor: {$ref: '#/components/schemas/NextCursor'}
      """;

  private static List<String> violations(String service) {
    CursorPagingContract.Documents documents =
        new CursorPagingContract.Documents() {
          private final CursorPagingContract.ClassPathDocuments platform =
              new CursorPagingContract.ClassPathDocuments(CursorPagingContractTest.class);

          @Override
          public JsonNode read(String name) {
            try {
              return switch (name) {
                case "/META-INF/openapi/service.yaml" -> YAML.readTree(service);
                case "/META-INF/openapi/common.yaml" -> YAML.readTree(COMMON);
                default -> platform.read(name);
              };
            } catch (Exception exception) {
              throw new IllegalStateException(exception);
            }
          }
        };
    return CursorPagingContract.violations("/META-INF/openapi/service.yaml", documents);
  }

  @Test
  void acceptsACursorListWhoseDefinitionsLiveInAnotherFileOfTheContract() {
    assertEquals(
        List.of(),
        violations(
            """
            openapi: 3.1.0
            info: {title: Service, version: '1'}
            components:
              schemas:
                Truncation:
                  type: object
                  properties:
                    next_cursor: {type: string, minLength: 1}
            paths:
              /things:
                get:
                  parameters:
                    - $ref: './common.yaml#/components/parameters/Cursor'
                    - {name: limit, in: query, schema: {type: integer, format: int32, minimum: 1, default: 20}}
                  responses:
                    '200':
                      description: A page
                      content:
                        application/json:
                          schema: {$ref: './common.yaml#/components/schemas/ThingPage'}
              /things/{id}/history:
                get:
                  parameters:
                    - {name: after_sequence, in: query, schema: {type: integer, format: int64}}
                    - {name: limit, in: query, schema: {type: integer}}
                  responses: {'200': {description: History}}
              /graph:
                get:
                  x-paging-nested: '#/components/schemas/Truncation/properties/next_cursor'
                  parameters:
                    - $ref: './common.yaml#/components/parameters/Cursor'
                    - {name: limit, in: query, schema: {type: integer, format: int32, minimum: 1, default: 3}}
                  responses: {'200': {description: A graph}}
              /top:
                get:
                  parameters:
                    - {name: limit, in: query, schema: {type: integer}}
                  responses: {'200': {description: The first few}}
            """));
  }

  @Test
  void refusesEveryOtherWayOfPagingAndEveryDepartureFromTheDefinition() {
    List<String> found =
        violations(
            """
            openapi: 3.1.0
            info: {title: Service, version: '1'}
            paths:
              /by-offset:
                parameters:
                  - {name: offset, in: query, schema: {type: integer}}
                get:
                  parameters:
                    - {name: limit, in: query, schema: {type: integer}}
                  responses: {'200': {description: A page}}
              /by-after:
                get:
                  parameters:
                    - {name: after, in: query, schema: {type: string}}
                  responses: {'200': {description: A page}}
              /loose-cursor:
                get:
                  parameters:
                    - {name: cursor, in: query, schema: {type: string, maxLength: 32}}
                    - {name: limit, in: query, schema: {type: integer, minimum: 1}}
                  responses:
                    '200':
                      description: A page
                      content:
                        application/json:
                          schema:
                            type: object
                            properties:
                              items: {type: array, items: {type: string}}
                              next_cursor: {type: [string, 'null']}
              /nested-wrong:
                get:
                  x-paging-nested: './common.yaml#/components/schemas/ThingPage/properties/next_cursor'
                  parameters:
                    - $ref: './common.yaml#/components/parameters/Cursor'
                    - {name: limit, in: query, schema: {type: integer, format: int32, minimum: 1, default: 3}}
                  responses: {'200': {description: A graph}}
              /no-next:
                get:
                  parameters:
                    - $ref: './common.yaml#/components/parameters/Cursor'
                  responses:
                    '200':
                      description: A page
                      content:
                        application/json:
                          schema: {type: object, properties: {items: {type: array}}}
            """);

    assertEquals(
        List.of(
            "/META-INF/openapi/service.yaml GET /by-offset pages by 'offset'; page by cursor",
            "/META-INF/openapi/service.yaml GET /by-after pages by 'after'; page by cursor",
            "/META-INF/openapi/service.yaml GET /loose-cursor has a cursor"
                + " {\"type\":\"string\",\"maxLength\":32}; paging-v1's Cursor is"
                + " {\"type\":\"string\",\"minLength\":1}",
            "/META-INF/openapi/service.yaml GET /loose-cursor has a limit"
                + " {\"type\":\"integer\",\"minimum\":1}; a limit is a positive int32 with a"
                + " positive default and no upper bound",
            "/META-INF/openapi/service.yaml GET /loose-cursor has a next_cursor"
                + " {\"type\":[\"string\",\"null\"]}; paging-v1's NextCursor is"
                + " {\"type\":[\"string\",\"null\"],\"minLength\":1}",
            "/META-INF/openapi/service.yaml GET /nested-wrong names a nested next_cursor"
                + " {\"type\":[\"string\",\"null\"],\"minLength\":1}; a nested"
                + " page's next_cursor is"
                + " paging-v1's Cursor {\"type\":\"string\",\"minLength\":1}",
            "/META-INF/openapi/service.yaml GET /no-next takes a cursor but no limit",
            "/META-INF/openapi/service.yaml GET /no-next takes a cursor but its JSON 200 response"
                + " has no next_cursor"),
        found);
  }

  @Test
  void anOpaqueContinuationIsAcceptedInBothDirections() throws Exception {
    var paging =
        new CursorPagingContract.ClassPathDocuments(getClass())
            .read("/META-INF/forwardmeasure/openapi/paging-v1.json");
    var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    String token =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(
                ("customer-record-".repeat(100) + "73").getBytes(StandardCharsets.UTF_8));
    for (String name : List.of("Cursor", "NextCursor")) {
      var schema = registry.getSchema(paging.at("/components/schemas/" + name));
      assertTrue(schema.validate(YAML.getNodeFactory().textNode(token)).isEmpty(), name);
      assertFalse(schema.validate(YAML.getNodeFactory().textNode("")).isEmpty(), name);
      assertEquals(
          name.equals("NextCursor"),
          schema.validate(YAML.getNodeFactory().nullNode()).isEmpty(),
          name);
    }
  }

  @Test
  void aCallerMayRequestAnyPositivePageSizeAndTheDefaultMustBeUsable() {
    String operation =
        """
        paths:
          /things:
            get:
              parameters:
                - $ref: './common.yaml#/components/parameters/Cursor'
                - name: limit
                  in: query
                  schema: {type: integer, format: int32, minimum: 1, %s}
              responses:
                '200':
                  content:
                    application/json:
                      schema: {$ref: './common.yaml#/components/schemas/ThingPage'}
        """;
    assertEquals(List.of(), violations(operation.formatted("default: 20")));
    for (String invalid :
        List.of(
            "default: 20, maximum: 100",
            "default: 20, exclusiveMaximum: 101",
            "default: 0",
            "default: 1.5",
            "default: 2147483648")) {
      assertEquals(1, violations(operation.formatted(invalid)).size(), invalid);
    }
  }

  @Test
  void checkpointFeedsNameTheirArrayAndRequireACursor() {
    String feed =
        """
        paths:
          /changes:
            get:
              x-paging-mode: checkpoint
              x-paging-items: records
              parameters:
                - {$ref: './common.yaml#/components/parameters/Cursor'}
                - {name: limit, in: query, schema: {type: integer, format: int32, minimum: 1, default: 20}}
              responses:
                '200':
                  content:
                    application/json:
                      schema:
                        type: object
                        properties:
                          records: {type: array, items: {type: string}}
                          next_cursor: {type: [string, 'null'], minLength: 1}
        """;
    assertEquals(List.of(), violations(feed));
    assertEquals(
        1, violations(feed.replace("x-paging-items: records", "x-paging-items: missing")).size());
    assertEquals(1, violations(feed.replace("x-paging-mode: checkpoint", "")).size());
  }

  @Test
  void thePlatformDefinitionIsWhatTheContractChecks() throws Exception {
    JsonNode paging =
        new CursorPagingContract.ClassPathDocuments(getClass())
            .read("/META-INF/forwardmeasure/openapi/paging-v1.json");
    assertEquals(
        YAML.readTree("{type: string, minLength: 1}"), paging.at("/components/schemas/Cursor"));
    assertEquals(
        YAML.readTree("{type: integer, format: int32, minimum: 1}"),
        paging.at("/components/schemas/PageSize"));
    assertEquals("cursor", paging.at("/components/parameters/Cursor/name").asText());
  }
}
