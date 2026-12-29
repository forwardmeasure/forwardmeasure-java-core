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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Each provider contract is the one its provenance names, on one https host, reading only. */
class ProviderContractsTest {
  private static byte[] resource(String file) throws IOException {
    try (var stream =
        ProviderContractsTest.class.getResourceAsStream("/META-INF/forwardmeasure/" + file)) {
      assertNotNull(stream, file);
      return stream.readAllBytes();
    }
  }

  @ParameterizedTest
  @CsvSource({
    "companies-house.openapi.json, companies-house-contract-provenance.json,"
        + " https://api.company-information.service.gov.uk, 18",
    "companies-house-documents.openapi.yaml, provider-contract-provenance.json,"
        + " https://document-api.company-information.service.gov.uk, 2",
    "gleif-lei-parents.openapi.yaml, provider-contract-provenance.json,"
        + " https://api.gleif.org/api/v1, 4",
    "sec-edgar-submissions.openapi.yaml, provider-contract-provenance.json,"
        + " https://data.sec.gov, 2",
    "sec-edgar-archives.openapi.yaml, provider-contract-provenance.json, https://www.sec.gov, 2"
  })
  void isPinnedAndOnlyReadsFromItsOneHost(
      String name, String provenance, String host, int operations) throws Exception {
    byte[] bytes = resource("openapi/" + name);
    assertEquals(
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
        JsonTrees.read(resource(provenance)).required(name).required("sha256").asText());
    var contract = LinearYamlFactory.mapper().readTree(bytes);
    assertEquals(1, contract.required("servers").size());
    assertEquals(host, contract.at("/servers/0/url").asText());
    Set<String> named = new TreeSet<>();
    for (JsonNode path : contract.required("paths")) {
      assertEquals(1, path.size());
      named.add(path.required("get").required("operationId").asText());
    }
    assertEquals(operations, named.size());
    references(contract)
        .forEach(
            target ->
                assertTrue(
                    target.startsWith("#/") && !contract.at(target.substring(1)).isMissingNode(),
                    target));
  }

  /** An edit to a published schema would make us read a filing as something it does not say. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "eis_Common.xsd",
        "eis_stateCodes.xsd",
        "eis_Schedule13D_Filer.xsd",
        "eis_Schedule13G_Filer.xsd"
      })
  void theSchemasOfTheSecAreUnchanged(String name) throws Exception {
    assertEquals(
        HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256").digest(resource("xsd/sec-edgar/" + name))),
        JsonTrees.read(resource("provider-contract-provenance.json"))
            .required("sec-edgar/" + name)
            .required("sha256")
            .asText());
  }

  /**
   * The contract is what its recorded sources build. Its checksum alone would accept an edit made
   * by hand to the contract and the provenance together.
   */
  @Test
  void companiesHouseContractIsWhatItsSourcesBuild() throws Exception {
    var script = Path.of("..", "scripts", "build-companies-house-contract.py");
    var build =
        new ProcessBuilder("python3", "-I", script.toString(), "--check")
            .redirectErrorStream(true)
            .start();
    String said = new String(build.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, build.waitFor(), said);
  }

  /**
   * A field with no type becomes untyped JSON, and a page whose items are not a list cannot load.
   */
  @Test
  void everyCompaniesHouseFieldHasATypeAndEveryPageAList() throws Exception {
    var contract = JsonTrees.read(resource("openapi/companies-house.openapi.json"));
    List<String> faults = new ArrayList<>();
    findFaults(contract.at("/components/schemas"), faults);
    assertEquals(List.of(), faults);
  }

  private static void findFaults(JsonNode node, List<String> faults) {
    if (node.path("properties").isObject())
      node.get("properties")
          .properties()
          .forEach(
              field -> {
                JsonNode declared = field.getValue();
                if (!declared.has("type") && !declared.has("$ref") && !declared.has("allOf"))
                  faults.add(field.getKey() + " has no type");
                if (field.getKey().equals("items")
                    && !declared.path("type").asText().equals("array"))
                  faults.add("items is not a list: " + declared);
              });
    node.forEach(child -> findFaults(child, faults));
  }

  private static Set<String> references(JsonNode node) {
    Set<String> found = new TreeSet<>();
    node.findValues("$ref").forEach(value -> found.add(value.asText()));
    return found;
  }
}
