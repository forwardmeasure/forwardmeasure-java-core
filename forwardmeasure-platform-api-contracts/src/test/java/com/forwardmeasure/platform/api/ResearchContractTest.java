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

package com.forwardmeasure.platform.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ResearchContractTest {
  private static byte[] resource(String file) throws IOException {
    try (var stream =
        ResearchContractTest.class.getResourceAsStream("/META-INF/forwardmeasure/" + file)) {
      assertNotNull(stream, file);
      return stream.readAllBytes();
    }
  }

  @Test
  void pinsTheExactResearchOperations() throws Exception {
    verify(
        "searxng.openapi.yaml",
        "https://docs.searxng.org/dev/search_api.html",
        "post",
        Map.of("/search", "search"));
    verify(
        "new-york-names.openapi.yaml",
        "https://dev.socrata.com/foundry/data.ny.gov/ekwr-p59j",
        "get",
        Map.of(
            "/api/views/{dataset}", "datasetMetadata", "/resource/{dataset}.json", "nameFilings"));
  }

  private static void verify(
      String name, String source, String method, Map<String, String> operations) throws Exception {
    byte[] bytes = resource("openapi/" + name);
    var pin = JsonTrees.read(resource("research-contract-provenance.json")).required(name);
    assertEquals("ForwardMeasure", pin.required("author").asText());
    assertEquals(source, pin.required("source_url").asText());
    assertEquals(
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
        pin.required("sha256").asText());
    var paths = LinearYamlFactory.mapper().readTree(bytes).required("paths");
    assertEquals(operations.size(), paths.size());
    operations.forEach(
        (path, operation) -> {
          var item = paths.required(path);
          assertEquals(1, item.size());
          assertEquals(operation, item.required(method).required("operationId").asText());
        });
  }
}
