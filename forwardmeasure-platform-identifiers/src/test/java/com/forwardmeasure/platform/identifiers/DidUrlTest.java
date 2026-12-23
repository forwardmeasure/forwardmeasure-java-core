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
package com.forwardmeasure.platform.identifiers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DidUrlTest {

  private static final DidUrl BASE = DidUrl.parse("did:fwm:bundle:fei/asyncapi/worker.yaml");

  @Test
  void parsesTheDidAndThePath() {
    assertEquals("did:fwm:bundle:fei", BASE.did().value());
    assertEquals("/asyncapi/worker.yaml", BASE.path());
    assertEquals("did:fwm:bundle:fei/asyncapi/worker.yaml", BASE.toString());
  }

  @Test
  void rejectsWhatIsNotADidUrlWithANormalizedPath() {
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a//b"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a/../b"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei?x=1/a"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei#f/a"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a?"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a#"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a?x=1 2"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a#f#g"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:FWM:bundle:fei/a"));
  }

  @Test
  void resolvesReferencesAsRfc3986DoesForAHierarchicalPath() {
    assertEquals("did:fwm:bundle:fei/asyncapi/common.yaml", BASE.resolve("common.yaml").toString());
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/schemas/a.yaml", BASE.resolve("./schemas/a.yaml").toString());
    assertEquals(
        "did:fwm:bundle:fei/openapi/api.yaml", BASE.resolve("../openapi/api.yaml").toString());
    assertEquals("did:fwm:bundle:fei/root.yaml", BASE.resolve("/root.yaml").toString());
    assertEquals(
        "did:fwm:bundle:other/x.yaml", BASE.resolve("did:fwm:bundle:other/x.yaml").toString());
  }

  @Test
  void rejectsReferencesThatLeaveTheBundleOrNameAnotherScheme() {
    assertThrows(IllegalArgumentException.class, () -> BASE.resolve("../../escape.yaml"));
    assertThrows(IllegalArgumentException.class, () -> BASE.resolve("https://example.com/a.yaml"));
  }

  @Test
  void parsesAndFormatsAQueryAndAFragment() {
    DidUrl pinned =
        DidUrl.parse(
            "did:fwm:bundle:entity-intelligence/resolution-application.contract.json"
                + "?version=3#/$defs/output");

    assertEquals("did:fwm:bundle:entity-intelligence", pinned.did().value());
    assertEquals("/resolution-application.contract.json", pinned.path());
    assertEquals("version=3", pinned.query());
    assertEquals("/$defs/output", pinned.fragment());
    assertEquals(java.util.Optional.of("3"), pinned.version());
    assertEquals(
        "did:fwm:bundle:entity-intelligence/resolution-application.contract.json"
            + "?version=3#/$defs/output",
        pinned.toString());
    assertEquals(
        "did:fwm:bundle:entity-intelligence/resolution-application.contract.json?version=3",
        pinned.resource().toString());

    DidUrl tenant =
        DidUrl.parse(
            "did:fwm:tenant:c0d34a2f-387e-4c89-9b84-75c5bbff9a61:bundle:fei/api.yaml?version=1.2.0");
    assertEquals(java.util.Optional.of("1.2.0"), tenant.version());
    assertEquals(null, tenant.fragment());

    DidUrl fragmentOnly = DidUrl.parse("did:fwm:bundle:fei/a.json#/components/schemas/Run?x");
    assertEquals(null, fragmentOnly.query());
    assertEquals("/components/schemas/Run?x", fragmentOnly.fragment());
    assertEquals(java.util.Optional.empty(), fragmentOnly.version());
  }

  @Test
  void pinsAndUnpinsAVersionKeepingTheRestOfTheDidUrl() {
    DidUrl reference = DidUrl.parse("did:fwm:bundle:selfsame/selfsame.openapi.yaml#/paths");

    assertEquals(
        "did:fwm:bundle:selfsame/selfsame.openapi.yaml?version=7#/paths",
        reference.withVersion("7").toString());
    assertEquals(
        "did:fwm:bundle:selfsame/selfsame.openapi.yaml?version=8#/paths",
        reference.withVersion("7").withVersion("8").toString());
    assertEquals(reference, reference.withVersion("7").withoutVersion());
    assertEquals(
        "did:fwm:bundle:selfsame/s.yaml?a=b&version=2",
        DidUrl.parse("did:fwm:bundle:selfsame/s.yaml?version=1&a=b").withVersion("2").toString());
    assertEquals(
        "did:fwm:bundle:selfsame/s.yaml?a=b",
        DidUrl.parse("did:fwm:bundle:selfsame/s.yaml?version=1&a=b").withoutVersion().toString());
    assertEquals(
        "did:fwm:bundle:selfsame/s.yaml#/x",
        DidUrl.parse("did:fwm:bundle:selfsame/s.yaml").withFragment("/x").toString());
  }

  @Test
  void refusesAnAmbiguousOrMalformedVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> DidUrl.parse("did:fwm:bundle:fei/a.yaml?version=1&version=2"));
    assertThrows(
        IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a.yaml?version="));
    assertThrows(
        IllegalArgumentException.class,
        () -> DidUrl.parse("did:fwm:bundle:fei/a.yaml?version=a/b"));
    assertThrows(
        IllegalArgumentException.class,
        () -> DidUrl.parse("did:fwm:bundle:fei/a.yaml").withVersion("not a version"));
  }

  @Test
  void resolvesQueriesAndFragmentsAsRfc3986Does() {
    DidUrl pinned = DidUrl.parse("did:fwm:bundle:fei/asyncapi/worker.yaml?version=4");

    // A reference with a path names its target unpinned: the base's query is not inherited.
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/common.yaml#/components",
        pinned.resolve("common.yaml#/components").toString());
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/common.yaml?format=json",
        pinned.resolve("common.yaml?format=json").toString());
    // A fragment-only reference stays in the same pinned document.
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/worker.yaml?version=4#/channels",
        pinned.resolve("#/channels").toString());
    // A query-only reference replaces the query and keeps the path.
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/worker.yaml?version=5",
        pinned.resolve("?version=5").toString());
    assertEquals(
        "did:fwm:bundle:other/x.yaml?version=2#/a",
        pinned.resolve("did:fwm:bundle:other/x.yaml?version=2#/a").toString());
  }

  @Test
  void recognisesDidUrlText() {
    assertTrue(DidUrl.isDidUrl("did:fwm:bundle:fei/a.yaml"));
    assertFalse(DidUrl.isDidUrl("https://example.com/a.yaml"));
    assertFalse(DidUrl.isDidUrl(null));
  }

  @Test
  void rejectsEmptyResolutionAndSchemeOnlyReferences() {
    assertThrows(IllegalArgumentException.class, () -> BASE.resolve("/"));
    assertThrows(IllegalArgumentException.class, () -> BASE.resolve(".."));
    assertThrows(IllegalArgumentException.class, () -> BASE.resolve("mailto:person@example.test"));
    assertThrows(IllegalArgumentException.class, () -> DidUrl.parse("did:fwm:bundle:fei/a/./b"));
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/folder/item:one.yaml",
        BASE.resolve("folder/item:one.yaml").toString());
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/common.yaml", BASE.resolve("././common.yaml").toString());
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/common.yaml",
        BASE.resolve("./folder//../common.yaml").toString());
  }
}
