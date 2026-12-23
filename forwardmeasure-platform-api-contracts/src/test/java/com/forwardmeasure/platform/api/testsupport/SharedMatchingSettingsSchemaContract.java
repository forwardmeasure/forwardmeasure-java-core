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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.forwardmeasure.platform.api.LinearYamlFactory;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * A product's copy of the matching settings schemas must stay the same as the shared ones: every
 * schema of the shared document, member for member. A field that takes entity profile catalogue
 * values (named in the shared document's catalogue values data file) is the one exception: the
 * product's build writes the catalogue's values after its prose
 * (forwardmeasure-platform-entity-profiles' CatalogueValueDocumentation), so its description begins
 * with the shared prose rather than equalling it.
 */
public abstract class SharedMatchingSettingsSchemaContract {
  private static final String SHARED = "/META-INF/forwardmeasure/openapi/matching-settings-v2.json";

  protected abstract String productDocument();

  @Test
  public final void publishedMatchingSettingsMatchTheSharedContract() throws Exception {
    try (var source = getClass().getResourceAsStream(productDocument());
        var canonical = getClass().getResourceAsStream(SHARED)) {
      assertNotNull(source, productDocument());
      assertNotNull(canonical, "Matching settings contract missing from the dependency artifact");
      var actual = LinearYamlFactory.mapper().readTree(source).path("components").path("schemas");
      var expected =
          com.forwardmeasure.platform.api.JsonTrees.mapper()
              .readTree(canonical)
              .path("components")
              .path("schemas");
      assertTrue(expected.size() > 0, SHARED + " has no schemas");
      Set<String> takingValues = new TreeSet<>();
      try (var data = getClass().getResourceAsStream(SHARED + ".catalogue-values.json")) {
        assertNotNull(data, "The shared document's catalogue values data file is missing");
        LinearYamlFactory.mapper()
            .readTree(data)
            .properties()
            .forEach(f -> takingValues.add(f.getKey()));
      }
      expected
          .properties()
          .forEach(
              schema ->
                  same(
                      schema.getValue(),
                      actual.required(schema.getKey()),
                      schema.getKey(),
                      takingValues));
    }
  }

  private static void same(
      JsonNode expected, JsonNode actual, String path, Set<String> takingValues) {
    if (expected.isObject() && actual.isObject()) {
      assertEquals(names(expected), names(actual), path);
      boolean documented = takingValues.contains("/components/schemas/" + path);
      expected
          .properties()
          .forEach(
              member -> {
                String at = path + "/" + member.getKey();
                JsonNode copy = actual.get(member.getKey());
                if (documented && member.getKey().equals("description")) {
                  String prose = member.getValue().asText();
                  String text = copy.asText();
                  assertTrue(
                      text.equals(prose) || text.startsWith(prose + "\n\n"),
                      () -> at + " does not begin with the shared prose: " + text);
                } else same(member.getValue(), copy, at, takingValues);
              });
    } else if (expected.isArray() && actual.isArray()) {
      assertEquals(expected.size(), actual.size(), path);
      for (int i = 0; i < expected.size(); i++)
        same(expected.get(i), actual.get(i), path + "/" + i, takingValues);
    } else assertEquals(expected, actual, path);
  }

  private static Set<String> names(JsonNode node) {
    Set<String> names = new TreeSet<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }
}
