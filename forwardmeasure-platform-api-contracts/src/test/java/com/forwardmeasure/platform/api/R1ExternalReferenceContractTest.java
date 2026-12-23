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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.forwardmeasure.platform.api.model.AssertionValueType;
import com.forwardmeasure.platform.api.model.DatePrecision;
import com.forwardmeasure.platform.api.model.DateWithPrecision;
import com.forwardmeasure.platform.api.model.EntityKind;
import com.forwardmeasure.platform.api.model.FactAssertion;
import com.forwardmeasure.platform.api.model.FactValue;
import com.forwardmeasure.platform.api.model.IdentifierAssertion;
import com.forwardmeasure.platform.api.model.QualifiedIdentifier;
import com.forwardmeasure.platform.api.r1consumer.model.ConsumerEvidence;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Risk R1 of the entity profile catalogue design, Java half. A product document (here the throwaway
 * {@code src/test/resources/r1-consumer}) refers to the platform's shared schemas by external
 * {@code $ref} into the platform jar's files, and its generator maps each one to the platform's
 * class. The product generates no class of its own for any of them, and its models carry the
 * platform's classes on the wire.
 */
class R1ExternalReferenceContractTest {
  private static final String CONSUMER_PACKAGE = "com.forwardmeasure.platform.api.r1consumer.model";

  /** Every platform schema the consumer reaches, directly or through another platform schema. */
  private static final List<String> REACHED =
      List.of(
          "EntityKind",
          "IdentifierAssertion",
          "FactAssertion",
          "FactValue",
          "AssertionValueType",
          "DateWithPrecision",
          "DatePrecision",
          "ZonedDateTimeWithPrecision",
          "LocalDateTimeWithPrecision",
          "DateTimePrecision",
          "Address",
          "QualifiedIdentifier");

  @Test
  void theProductGeneratesOnlyItsOwnModel() throws Exception {
    Path generated =
        Path.of(System.getProperty("basedir", "."))
            .resolve(
                "target/generated-test-sources/r1-consumer-java/src/main/java/"
                    + CONSUMER_PACKAGE.replace('.', '/'));
    try (Stream<Path> files = Files.list(generated)) {
      assertEquals(
          List.of("ConsumerEvidence.java"),
          files.map(file -> file.getFileName().toString()).sorted().toList());
    }
  }

  @Test
  void noSharedSchemaBecomesAProductClass() {
    for (String name : REACHED)
      assertThrows(
          ClassNotFoundException.class,
          () -> Class.forName(CONSUMER_PACKAGE + "." + name),
          name + " was generated as a product class");
  }

  @Test
  void theProductModelHoldsThePlatformClasses() throws Exception {
    assertEquals(
        EntityKind.class, ConsumerEvidence.class.getMethod("getEntityKind").getReturnType());
    assertEquals(
        QualifiedIdentifier.class,
        ConsumerEvidence.class.getMethod("getQualified").getReturnType());
    assertEquals(IdentifierAssertion.class, elementType("getIdentifiers"));
    assertEquals(FactAssertion.class, elementType("getFacts"));
  }

  @Test
  void aProductRecordCarriesThePlatformValuesOnTheWire() throws Exception {
    var evidence =
        new ConsumerEvidence()
            .entityKind(EntityKind.PHYSICAL_ASSET)
            .entitySubtype("aircraft")
            .identifiers(
                List.of(
                    new IdentifierAssertion()
                        .assertionType(IdentifierAssertion.AssertionTypeEnum.IDENTIFIER)
                        .scheme("aircraft_registration")
                        .issuer("US")
                        .valueRaw("N512GV")))
            .facts(
                List.of(
                    new FactAssertion()
                        .assertionType(FactAssertion.AssertionTypeEnum.FACT)
                        .key("year_built")
                        .value(
                            new FactValue()
                                .valueType(AssertionValueType.DATE)
                                .valueDate(
                                    new DateWithPrecision()
                                        .value("2004")
                                        .precision(DatePrecision.YEAR)))));
    var json = JsonTrees.mapper();
    JsonNode wire = json.valueToTree(evidence);
    assertEquals("physical_asset", wire.at("/entity_kind").asText());
    assertEquals("US", wire.at("/identifiers/0/issuer").asText());
    assertEquals("N512GV", wire.at("/identifiers/0/value_raw").asText());
    assertEquals("year", wire.at("/facts/0/value/value_date/precision").asText());
    assertEquals(evidence, json.treeToValue(wire, ConsumerEvidence.class));
  }

  /**
   * The generator dereferences an external {@code $ref} of a 3.1 document into an inline copy and
   * names the copy by its title. A platform schema without its own name as title would become a
   * product class under an invented name, and no mapping would catch it.
   */
  @Test
  void everySharedSchemaNamesItselfAsItsTitle() throws Exception {
    for (String document :
        List.of(
            "entity-profile-catalogue-v1.json",
            "extracted-evidence-v1.json",
            "entity-kind-v1.json")) {
      try (var stream =
          getClass().getResourceAsStream("/META-INF/forwardmeasure/openapi/" + document)) {
        assertNotNull(stream, document);
        JsonTrees.mapper()
            .readTree(stream)
            .at("/components/schemas")
            .properties()
            .forEach(
                schema ->
                    assertEquals(
                        schema.getKey(),
                        schema.getValue().path("title").asText(),
                        document + " " + schema.getKey()));
      }
    }
  }

  private static Type elementType(String getter) throws Exception {
    return ((ParameterizedType) ConsumerEvidence.class.getMethod(getter).getGenericReturnType())
        .getActualTypeArguments()[0];
  }
}
