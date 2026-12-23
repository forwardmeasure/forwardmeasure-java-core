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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.openworkflow.common.model.Violation;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;

class SharedProblemContractTest {
  private static final String STATUS = ContractJson.name(Problem::getStatus);
  private static final String VIOLATIONS = ContractJson.name(Problem::getViolations);
  private static final String CODE = ContractJson.name(Violation::getCode);

  private static final ObjectMapper JSON = JsonTrees.mapper();

  @Test
  void emittedProblemsValidateWithBothNullIncludingAndNullOmittingMappers() throws Exception {
    var problem =
        new Problem()
            .type(PlatformProblemType.BAD_REQUEST.getValue())
            .title("Bad Request")
            .status(400);
    var schema = schema();
    for (JsonInclude.Include mode :
        new JsonInclude.Include[] {JsonInclude.Include.ALWAYS, JsonInclude.Include.NON_NULL}) {
      var mapper = JsonTrees.mapper().setSerializationInclusion(mode);
      ObjectNode body = mapper.valueToTree(problem);
      assertTrue(schema.validate(body).isEmpty(), () -> schema.validate(body).toString());
      assertEquals(problem, mapper.treeToValue(body, Problem.class));
    }
    assertEquals(
        java.util.List.of(), problem.getViolations(), "Preserve the existing model default");
  }

  @Test
  void nullableEvidenceIsAcceptedButRequiredFieldsAndTypesRemainEnforced() throws Exception {
    var problem =
        new Problem()
            .type(PlatformProblemType.BAD_REQUEST.getValue())
            .title("Bad Request")
            .status(400)
            .addViolationsItem(
                new Violation()
                    .field("source.uri")
                    .code(PlatformViolationCode.REQUIRED.getValue())
                    .message("must not be blank")
                    .rejectedValue(null));
    ObjectNode body = JSON.valueToTree(problem);
    var schema = schema();
    assertTrue(schema.validate(body).isEmpty(), () -> schema.validate(body).toString());
    assertFalse(schema.validate(body.deepCopy().putNull(STATUS)).isEmpty());
    assertFalse(schema.validate(body.deepCopy().put(STATUS, 600)).isEmpty());
    assertFalse(schema.validate(body.deepCopy().put(STATUS, "400")).isEmpty());
    ObjectNode invalidViolation = body.deepCopy();
    ((ObjectNode) invalidViolation.path(VIOLATIONS).get(0)).remove("message");
    assertFalse(schema.validate(invalidViolation).isEmpty());
    assertFalse(schema.validate(body.deepCopy().put("unrecognized", true)).isEmpty());
  }

  /**
   * A problem says which error it is, for a program to act on: never about:blank or any other type
   * outside ForwardMeasure's, and every violation names its code. Callers decide on them, not on
   * the text.
   */
  @Test
  void aProblemNamesItsTypeAndEachViolationItsCode() throws Exception {
    var schema = schema();
    ObjectNode body =
        JSON.valueToTree(
            new Problem()
                .type(PlatformProblemType.BAD_REQUEST.getValue())
                .title("Bad Request")
                .status(400)
                .addViolationsItem(
                    new Violation()
                        .field("source.uri")
                        .code(PlatformViolationCode.REQUIRED.getValue())
                        .message("must not be null")));
    assertTrue(schema.validate(body).isEmpty(), () -> schema.validate(body).toString());
    for (String type :
        new String[] {"about:blank", "https://forwardmeasure.com/problems/x", "urn:other:x:y"}) {
      assertFalse(schema.validate(body.deepCopy().put("type", type)).isEmpty(), type);
    }
    assertFalse(schema.validate(body.deepCopy().without("type")).isEmpty(), "type is required");
    // A product's own type has the same form as the platform's.
    assertTrue(
        schema
            .validate(
                body.deepCopy()
                    .put(
                        "type",
                        "urn:forwardmeasure:entity-intelligence:resolution-comparison-stale"))
            .isEmpty());
    Problem withProductCode =
        new Problem()
            .type(PlatformProblemType.BAD_REQUEST.getValue())
            .title("Bad Request")
            .status(400)
            .addViolationsItem(
                new Violation()
                    .field("source.uri")
                    .code("source_" + "validation_".repeat(12) + "failed")
                    .message("Source validation failed"));
    assertTrue(schema.validate(JSON.valueToTree(withProductCode)).isEmpty());
    ObjectNode uncoded = body.deepCopy();
    ((ObjectNode) uncoded.path(VIOLATIONS).get(0)).remove(CODE);
    assertFalse(schema.validate(uncoded).isEmpty(), "a violation's code is required");
    ObjectNode prose = body.deepCopy();
    ((ObjectNode) prose.path(VIOLATIONS).get(0)).put(CODE, "Must Not Be Null");
    assertFalse(schema.validate(prose).isEmpty(), "a code is an identifier, not a sentence");
    for (PlatformProblemType type : PlatformProblemType.values()) {
      assertTrue(
          schema.validate(body.deepCopy().put("type", type.getValue())).isEmpty(), type.name());
    }
  }

  private static Schema schema() throws Exception {
    try (var stream =
        SharedProblemContractTest.class.getResourceAsStream(
            "/META-INF/forwardmeasure/openapi/problem-v1.json")) {
      assertNotNull(stream);
      var document = JSON.readTree(stream);
      ObjectNode root = JSON.createObjectNode().put("$ref", "#/components/schemas/Problem");
      root.set("components", document.required("components"));
      return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(root);
    }
  }
}
