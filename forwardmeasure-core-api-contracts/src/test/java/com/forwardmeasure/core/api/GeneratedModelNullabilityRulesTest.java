/*
 * Licensed to the Apache Software Foundation (ASF) under one or more contributor license
 * agreements. See the NOTICE file distributed with this work for additional information regarding
 * copyright ownership. The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with the License. You may obtain
 * a copy of the License at https://www.apache.org/licenses/LICENSE-2.0 Unless required by applicable
 * law or agreed to in writing, software distributed under the License is distributed on an "AS IS"
 * BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 * for the specific language governing permissions and limitations under the License.
 */
package com.forwardmeasure.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.core.api.model.EntityKind;
import com.forwardmeasure.core.api.model.IdentifierAssertion;
import com.forwardmeasure.core.api.model.MatchingEvidenceWeights;
import com.forwardmeasure.core.api.model.MatchingSettings;
import com.forwardmeasure.core.api.r1consumer.model.ConsumerEvidence;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.Problem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/**
 * Part A nullability, requiredness, default, and immutability rules across all four rows of the
 * generated-model contract (Failure Table rows 1–4).
 */
class GeneratedModelNullabilityRulesTest {
  private static final ObjectMapper JSON = JsonTrees.mapper();

  @Test
  void generatedModelsCarryNullMarked() {
    assertNotNull(Problem.class.getAnnotation(NullMarked.class));
    assertNotNull(MatchingSettings.class.getAnnotation(NullMarked.class));
    assertNotNull(ConsumerEvidence.class.getAnnotation(NullMarked.class));
  }

  /** Row 1: required, not nullable — rejects null on setter/constructor and unset on getter. */
  @Test
  void requiredNonNullableRejectsNullAndUnset() {
    var problem = new Problem();
    NullPointerException unset = assertThrows(NullPointerException.class, problem::getType);
    assertEquals("type", unset.getMessage());

    NullPointerException onFluent =
        assertThrows(NullPointerException.class, () -> problem.title(null));
    assertEquals("title", onFluent.getMessage());

    NullPointerException onSetter =
        assertThrows(NullPointerException.class, () -> problem.setStatus(null));
    assertEquals("status", onSetter.getMessage());

    NullPointerException onCtor =
        assertThrows(
            NullPointerException.class,
            () -> new Problem(PlatformProblemType.BAD_REQUEST.getValue(), null, 400));
    assertEquals("title", onCtor.getMessage());

    // Serialising a model with an unset required property fails loudly instead of writing a
    // contract-breaking body.
    assertThrows(
        IllegalArgumentException.class,
        () -> ContractJson.write(new Problem().title("Incomplete")));
  }

  /**
   * Row 2: optional, not nullable, with default — initialised to immutable default, rejects null
   * (never silently substitutes the default), always written on the wire, and defensively copied.
   */
  @Test
  void optionalNonNullableWithDefaultRejectsNullAndAlwaysWritesDefault() {
    var settings = new MatchingSettings();
    assertEquals(Map.of(), settings.getEvidenceWeights());
    assertThrows(
        UnsupportedOperationException.class,
        () -> settings.getEvidenceWeights().put("person", new MatchingEvidenceWeights()));

    NullPointerException onFluent =
        assertThrows(NullPointerException.class, () -> settings.evidenceWeights(null));
    assertEquals("evidence_weights", onFluent.getMessage());

    NullPointerException onSetter =
        assertThrows(NullPointerException.class, () -> settings.setEvidenceWeights(null));
    assertEquals("evidence_weights", onSetter.getMessage());

    // Default is always written on the wire (never omitted or null).
    JsonNode wire = ContractJson.write(settings);
    assertTrue(wire.has("evidence_weights"), wire.toString());
    assertTrue(wire.get("evidence_weights").isObject(), wire.toString());
    assertEquals(0, wire.get("evidence_weights").size());

    // Defensive copy on set: mutating the caller's map after set does not mutate the model.
    var callerMap = new HashMap<String, MatchingEvidenceWeights>();
    callerMap.put("person", new MatchingEvidenceWeights());
    settings.evidenceWeights(callerMap);
    callerMap.clear();
    assertEquals(1, settings.getEvidenceWeights().size());
    assertThrows(UnsupportedOperationException.class, () -> settings.getEvidenceWeights().clear());
  }

  /**
   * Row 3: optional, not nullable, no default — starts absent (omitted on wire), rejects null on
   * setter.
   */
  @Test
  void optionalNonNullableWithoutDefaultRejectsNullAndOmitsWhenAbsent() {
    var evidence = new ConsumerEvidence(EntityKind.PERSON, List.of(), List.of());
    assertNull(evidence.getNote());
    assertFalse(ContractJson.write(evidence).has("note"));

    NullPointerException onFluent =
        assertThrows(NullPointerException.class, () -> evidence.note(null));
    assertEquals("note", onFluent.getMessage());

    NullPointerException onSetter =
        assertThrows(NullPointerException.class, () -> evidence.setNote(null));
    assertEquals("note", onSetter.getMessage());

    evidence.note("verified");
    assertEquals("verified", ContractJson.write(evidence).get("note").textValue());
  }

  /**
   * Row 4: optional, nullable — accepts null and preserves RFC 7396 named-null tracking ({@code
   * names<Property>()}).
   */
  @Test
  void optionalNullableAcceptsNullAndTracksNamedNulls() {
    var problem = new Problem(PlatformProblemType.BAD_REQUEST.getValue(), "Bad Request", 400);
    assertFalse(problem.namesDetail());
    assertNull(problem.getDetail());
    assertFalse(ContractJson.write(problem).has("detail"));

    problem.detail(null);
    assertTrue(problem.namesDetail());
    assertNull(problem.getDetail());
    assertFalse(ContractJson.write(problem).has("detail"));
  }

  /** Collections are defensively copied on construction and mutation. */
  @Test
  void requiredCollectionsAreDefensivelyCopied() {
    var identifier =
        new IdentifierAssertion(
                IdentifierAssertion.AssertionTypeEnum.IDENTIFIER, "aircraft_registration", "N512GV")
            .issuer("US");
    var ids = new ArrayList<>(List.of(identifier));
    var evidence = new ConsumerEvidence(EntityKind.PERSON, ids, List.of());
    ids.clear();
    assertEquals(List.of(identifier), evidence.getIdentifiers());
    assertThrows(UnsupportedOperationException.class, () -> evidence.getIdentifiers().clear());
    assertThrows(
        NullPointerException.class, () -> new ConsumerEvidence(EntityKind.PERSON, null, List.of()));
  }

  /** Incoming JSON with null or missing non-nullable fields fails Jackson deserialisation. */
  @Test
  void deserialisationRejectsForbiddenNullsAndMissingRequiredFields() {
    assertThrows(
        Exception.class,
        () ->
            JSON.readValue(
                "{\"type\":\"urn:forwardmeasure:platform:bad-request\",\"title\":null,\"status\":400}",
                Problem.class));
    assertThrows(
        Exception.class,
        () ->
            JSON.readValue(
                "{\"type\":\"urn:forwardmeasure:platform:bad-request\",\"status\":400}",
                Problem.class));
    assertThrows(
        Exception.class,
        () -> JSON.readValue("{\"evidence_weights\":null}", MatchingSettings.class));
  }
}
