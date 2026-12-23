/*
 * Copyright (c) 2026 ForwardMeasure, Inc. All rights reserved.
 *
 * This file is part of ForwardMeasure Platform and is
 * proprietary and confidential. Unauthorized copying, modification,
 * distribution or use of this file, via any medium, is strictly
 * prohibited without the prior written permission of
 * ForwardMeasure, Inc.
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
