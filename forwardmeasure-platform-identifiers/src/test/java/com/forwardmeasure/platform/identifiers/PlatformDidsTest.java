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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PlatformDidsTest {

  private static final PlatformDids DIDS = new PlatformDids("fwm");

  @Test
  void mintsBundleAndEntityDidsWithTheConfiguredMethod() {
    UUID tenant = UUID.fromString("c0d34a2f-387e-4c89-9b84-75c5bbff9a61");
    UUID subject = UUID.fromString("0b7e8a8e-9d5c-4f0e-8f53-2b1d6b1c7e11");

    assertEquals("did:fwm:bundle:fei", DIDS.bundle("fei").value());
    assertEquals(
        "did:fwm:bundle:fei/asyncapi/worker.yaml",
        DIDS.bundleResource("fei", "/asyncapi/worker.yaml").toString());
    assertEquals("did:fwm:entity:" + tenant + ":" + subject, DIDS.entity(tenant, subject).value());
    assertEquals(
        "did:kriyagentic:bundle:fei", new PlatformDids("kriyagentic").bundle("fei").value());
  }

  @Test
  void rendersTheBundleDidTokenWithTheMethodAndWorkflowNamespace() {
    String definition = "endpoint: @BUNDLE_DID@/worker.yaml\nother: @BUNDLE_DID@/api.yaml\n";

    assertEquals(
        "endpoint: did:fwm:bundle:fei/worker.yaml\nother: did:fwm:bundle:fei/api.yaml\n",
        DIDS.renderBundleDid(definition, "fei"));
    assertEquals("no token here", DIDS.renderBundleDid("no token here", "fei"));
  }

  @Test
  void listsTheBundleAliasesATextNames() {
    String definition =
        "a: \"@BUNDLE_DID:selfsame@/selfsame.openapi.yaml\"\n"
            + "b: '@BUNDLE_DID:indexical@/indexical.openapi.yaml'\n"
            + "c: \"@BUNDLE_DID@/own.contract.json#/$defs/input\"\n"
            + "d: {endpoint: @BUNDLE_DID:selfsame@/other.yaml, x: 1}\n";

    assertEquals(Set.of("indexical", "selfsame"), PlatformDids.bundleAliases(definition));
    assertEquals(Set.of(), PlatformDids.bundleAliases("no token here, only @BUNDLE_DID@"));
    assertThrows(
        BundleAliasRefused.class, () -> PlatformDids.bundleAliases("@BUNDLE_DID:-bad@/a.yaml"));
  }

  @Test
  void rendersOwnAndAliasTokensWithoutPinning() {
    Did own = DIDS.bundle("entity-intelligence");
    Map<String, Did> bundles = Map.of("selfsame", DIDS.bundle("selfsame"));

    assertEquals(
        "x: did:fwm:bundle:entity-intelligence/a.json#/$defs/input\n"
            + "y: \"did:fwm:bundle:selfsame/selfsame.openapi.yaml\"\n"
            + "z: did:fwm:bundle:selfsame",
        PlatformDids.renderBundleDids(
            "x: @BUNDLE_DID@/a.json#/$defs/input\n"
                + "y: \"@BUNDLE_DID:selfsame@/selfsame.openapi.yaml\"\n"
                + "z: @BUNDLE_DID:selfsame@",
            own,
            bundles));
  }

  @Test
  void rendersEveryReferencePinnedToItsRegistryVersionAndKeepsTheFragment() {
    Did own = DIDS.bundle("entity-intelligence");
    Did tenantBundle =
        Did.parse("did:fwm:tenant:c0d34a2f-387e-4c89-9b84-75c5bbff9a61:bundle:selfsame");
    AtomicInteger asked = new AtomicInteger();
    Map<String, String> versions =
        Map.of(
            "did:fwm:bundle:entity-intelligence/resolution-application.contract.json",
            "3",
            tenantBundle + "/selfsame.openapi.yaml",
            "7");

    String rendered =
        PlatformDids.renderBundleReferences(
            "input: \"@BUNDLE_DID@/resolution-application.contract.json#/$defs/output\"\n"
                + "call: '@BUNDLE_DID:selfsame@/selfsame.openapi.yaml'\n"
                + "bare: @BUNDLE_DID@\n",
            own,
            Map.of("selfsame", tenantBundle),
            resource -> {
              asked.incrementAndGet();
              assertEquals(null, resource.query());
              assertEquals(null, resource.fragment());
              return versions.get(resource.toString());
            });

    assertEquals(
        "input: \"did:fwm:bundle:entity-intelligence/resolution-application.contract.json"
            + "?version=3#/$defs/output\"\n"
            + "call: '"
            + tenantBundle
            + "/selfsame.openapi.yaml?version=7'\n"
            + "bare: did:fwm:bundle:entity-intelligence\n",
        rendered);
    assertEquals(2, asked.get());
    assertEquals(
        Optional.of("3"),
        DidUrl.parse(
                "did:fwm:bundle:entity-intelligence/resolution-application.contract.json"
                    + "?version=3#/$defs/output")
            .version());
  }

  @Test
  void refusesEveryUndeclaredAliasMalformedTokenAndPresetQueryAtOnce() {
    Did own = DIDS.bundle("entity-intelligence");
    BundleAliasRefused refused =
        assertThrows(
            BundleAliasRefused.class,
            () ->
                PlatformDids.renderBundleReferences(
                    "a: @BUNDLE_DID:selfsame@/s.yaml\n"
                        + "b: @BUNDLE_DID:nexograph@/n.yaml\n"
                        + "c: @BUNDLE_DID:.bad@/x.yaml\n"
                        + "d: @BUNDLE_DID@/own.yaml?version=2\n"
                        + "e: @BUNDLE_DID:unterminated\n",
                    own,
                    Map.of(),
                    resource -> "1"));

    assertEquals(
        List.of(
            "a bundle DID token is left unrendered",
            "a bundle reference already carries a query: @BUNDLE_DID@/own.yaml?version=2",
            "malformed bundle alias token @BUNDLE_DID:.bad@/x.yaml",
            "undeclared bundle alias 'nexograph'",
            "undeclared bundle alias 'selfsame'"),
        refused.reasons());
    assertThrows(
        BundleAliasRefused.class,
        () -> PlatformDids.renderBundleDids("@BUNDLE_DID:selfsame@/s.yaml", own, Map.of()));
    assertThrows(
        BundleAliasRefused.class,
        () -> PlatformDids.renderBundleReferences("@BUNDLE_DID@/s.yaml", own, Map.of(), r -> null));
  }

  @Test
  void readsTheWorkflowNamespaceOnlyFromThisPlatformsBundleDids() {
    assertEquals(Optional.of("fei"), DIDS.workflowNamespace(Did.parse("did:fwm:bundle:fei")));
    assertEquals(Optional.empty(), DIDS.workflowNamespace(Did.parse("did:other:bundle:fei")));
    assertEquals(Optional.empty(), DIDS.workflowNamespace(Did.parse("did:fwm:entity:fei")));
    assertEquals(Optional.empty(), DIDS.workflowNamespace(Did.parse("did:fwm:bundle:fei:extra")));
  }

  @Test
  void readsTheEntitySubjectOnlyFromThisTenantsCanonicalEntityDids() {
    UUID tenant = UUID.fromString("c0d34a2f-387e-4c89-9b84-75c5bbff9a61");
    UUID otherTenant = UUID.fromString("5a1f3c9e-0d2b-4b7a-8e61-3f9c2d7a4b10");
    UUID subject = UUID.fromString("0b7e8a8e-9d5c-4f0e-8f53-2b1d6b1c7e11");

    assertEquals(Optional.of(subject), DIDS.entitySubject(tenant, DIDS.entity(tenant, subject)));
    assertEquals(Optional.empty(), DIDS.entitySubject(otherTenant, DIDS.entity(tenant, subject)));
    assertEquals(
        Optional.empty(),
        DIDS.entitySubject(tenant, new PlatformDids("other").entity(tenant, subject)));
    assertEquals(Optional.empty(), DIDS.entitySubject(tenant, DIDS.bundle("fei")));
    // Only the canonical spelling DIDS.entity mints names a subject.
    assertEquals(
        Optional.empty(),
        DIDS.entitySubject(
            tenant,
            Did.parse("did:fwm:entity:" + tenant + ":" + subject.toString().toUpperCase())));
    assertEquals(
        Optional.empty(),
        DIDS.entitySubject(tenant, Did.parse("did:fwm:entity:" + tenant + ":" + subject + ":x")));
    assertEquals(
        Optional.empty(),
        DIDS.entitySubject(tenant, Did.parse("did:fwm:entity:" + tenant + ":not-a-uuid")));
  }

  @Test
  void rejectsInvalidMethodsAndWorkflowNamespaces() {
    assertThrows(IllegalArgumentException.class, () -> new PlatformDids("FWM"));
    assertThrows(IllegalArgumentException.class, () -> new PlatformDids("f-w-m"));
    assertThrows(IllegalArgumentException.class, () -> DIDS.bundle("fei:x"));
    assertThrows(IllegalArgumentException.class, () -> DIDS.bundle(""));
  }
}
