/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.core.followthemoney;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FtmModelTest {

  private final FtmModel model = FtmModel.pinned();

  @Test
  void thePinnedReleaseHasEverySchema() {
    assertEquals("4.13.0", model.version());
    assertEquals(71, model.schemaNames().size());
    assertTrue(model.schema("Thing").orElseThrow().isAbstract());
    assertFalse(model.schema("Person").orElseThrow().isAbstract());
  }

  @Test
  void inheritanceIsResolved() {
    assertTrue(model.isA("Person", "LegalEntity"));
    assertTrue(model.isA("Person", "Thing"));
    assertTrue(model.isA("Company", "Organization"));
    assertTrue(model.isA("Company", "Asset"));
    assertFalse(model.isA("Organization", "Asset"));
    assertFalse(model.isA("NoSuchSchema", "Thing"));
    assertEquals("Thing", model.property("Person", "name").orElseThrow().definedOn());
    assertEquals("date", model.property("Person", "birthDate").orElseThrow().type());
    assertTrue(model.property("Organization", "birthDate").isEmpty());
    assertTrue(model.properties("Vessel").containsKey("imoNumber"));
    assertTrue(model.properties("Vessel").containsKey("registrationNumber"));
  }

  @Test
  void edgesAndRangesAreKnown() {
    FtmSchema ownership = model.schema("Ownership").orElseThrow();
    assertEquals(new FtmSchema.Edge("owner", "asset"), ownership.edge());
    assertTrue(model.accepts("Ownership", "asset", "Company"));
    assertTrue(model.accepts("Ownership", "asset", "BankAccount"));
    assertFalse(model.accepts("Ownership", "asset", "Organization"));
    assertTrue(model.accepts("Ownership", "owner", "Person"));
    assertFalse(model.accepts("Associate", "associate", "Organization"));
    assertFalse(model.accepts("Ownership", "percentage", "Company"));
  }

  @Test
  void closedTypesKnowTheirValues() {
    assertTrue(model.allowedValues("topic").orElseThrow().contains("sanction"));
    assertTrue(model.allowedValues("topic").orElseThrow().contains("role.pep"));
    assertEquals(76, model.allowedValues("topic").orElseThrow().size());
    assertEquals(3, model.allowedValues("gender").orElseThrow().size());
    assertTrue(model.allowedValues("string").isEmpty());
  }

  @Test
  void anAlteredFileIsRefused() {
    IllegalStateException ex =
        assertThrows(IllegalStateException.class, () -> FtmModel.load("0.0.0-tampered"));
    assertTrue(ex.getMessage().contains("Thing.yaml"), ex.getMessage());
    assertThrows(IllegalStateException.class, () -> FtmModel.load("9.9.9"));
  }
}
