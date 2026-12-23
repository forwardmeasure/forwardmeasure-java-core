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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.forwardmeasure.platform.api.model.DecimalValue;
import com.forwardmeasure.platform.api.model.MatchingEvidenceWeights;
import com.forwardmeasure.platform.api.model.MatchingSettings;
import com.forwardmeasure.platform.api.testsupport.SharedMatchingSettingsSchemaContract;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Matching settings v2: evidence weights per entity profile, and the ATTRIBUTE family. */
class MatchingSettingsV2ContractTest extends SharedMatchingSettingsSchemaContract {
  private static final String V2 = "/META-INF/forwardmeasure/openapi/matching-settings-v2.json";

  @Override
  protected String productDocument() {
    return V2;
  }

  @Test
  void weightsArePerProfile() throws Exception {
    JsonNode v2 = schemas(V2);
    assertEquals(
        "#/components/schemas/MatchingEvidenceWeights",
        v2.at("/MatchingSettings/properties/evidence_weights/additionalProperties/$ref").asText());
    assertFalse(v2.at("/MatchingSettings/properties").has("person_evidence_weights"));
    assertFalse(v2.at("/MatchingSettings/properties").has("organization_evidence_weights"));
    try (var stream =
        MatchingSettingsV2ContractTest.class.getResourceAsStream(
            "/META-INF/forwardmeasure/openapi/matching-evidence-weights-catalogue-v2.json")) {
      assertEquals(
          "Attributes",
          JsonTrees.mapper().readTree(stream).at("/settings/attribute/label").asText());
    }
    assertFalse(v2.toString().contains("x-setting"));
  }

  @Test
  void weightsPerProfileRoundTripThroughTheGeneratedModels() throws Exception {
    var settings =
        new MatchingSettings()
            .evidenceWeights(
                Map.of(
                    "person",
                    new MatchingEvidenceWeights().name(decimal(0.45)).date(decimal(0.35)),
                    "physical_asset/aircraft",
                    new MatchingEvidenceWeights()
                        .identifier(decimal(0.65))
                        .attribute(decimal(0.10))));
    var json = JsonTrees.mapper();
    JsonNode wire = json.valueToTree(settings);
    assertEquals(
        0.65,
        wire.at("/evidence_weights/physical_asset~1aircraft/identifier/value_decimal").asDouble());
    assertEquals("decimal", wire.at("/evidence_weights/person/name/value_type").asText());
    assertEquals(settings, json.treeToValue(wire, MatchingSettings.class));
  }

  @Test
  void aV1WeightSetIsNotAV2Setting() throws Exception {
    var json = JsonTrees.mapper();
    var v1 = json.createObjectNode();
    v1.putObject("person_evidence_weights");
    // The closed schema refuses the v1 field by name (the shared templates' any-setter, which
    // Jackson reports as a databind failure, so every framework answers it as a bad request).
    var refused =
        assertThrows(
            com.fasterxml.jackson.databind.DatabindException.class,
            () -> json.treeToValue(v1, MatchingSettings.class));
    assertTrue(refused.getMessage().contains("person_evidence_weights"), refused.getMessage());
  }

  private static DecimalValue decimal(double value) {
    return new DecimalValue().valueType(DecimalValue.ValueTypeEnum.DECIMAL).valueDecimal(value);
  }

  private static JsonNode schemas(String resource) throws Exception {
    try (var stream = MatchingSettingsV2ContractTest.class.getResourceAsStream(resource)) {
      assertNotNull(stream, resource);
      return JsonTrees.mapper().readTree(stream).path("components").path("schemas");
    }
  }
}
