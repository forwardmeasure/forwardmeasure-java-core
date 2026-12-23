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

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GleifContractTest {
  private static byte[] resource(String file) throws IOException {
    try (var stream =
        GleifContractTest.class.getResourceAsStream("/META-INF/forwardmeasure/" + file)) {
      assertNotNull(stream, file);
      return stream.readAllBytes();
    }
  }

  @Test
  void provenancePinsTheExactPublishedOperation() throws Exception {
    String name = "gleif-lei-records.openapi.yaml";
    byte[] bytes = resource("openapi/" + name);
    var pin =
        new ObjectMapper().readTree(resource("gleif-contract-provenance.json")).required(name);
    assertEquals("ForwardMeasure", pin.required("author").asText());
    assertEquals("https://api.gleif.org/docs", pin.required("source_url").asText());
    assertEquals(
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
        pin.required("sha256").asText());
    var document = LinearYamlFactory.mapper().readTree(bytes);
    assertEquals(1, document.required("servers").size());
    assertEquals("https://api.gleif.org/api/v1", document.at("/servers/0/url").asText());
    assertEquals(1, document.required("paths").size());
    var path = document.required("paths").required("/lei-records");
    assertEquals(1, path.size());
    var get = path.required("get");
    assertEquals("searchRecords", get.required("operationId").asText());
    var names = new HashSet<String>();
    for (var param : get.required("parameters")) {
      assertEquals("query", param.required("in").asText());
      names.add(param.required("name").asText());
    }
    assertEquals(
        Set.of("filter[lei]", "filter[entity.legalName]", "page[number]", "page[size]"), names);
  }
}
