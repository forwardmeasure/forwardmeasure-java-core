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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class JsonTreesDecimalRuleTest {
  private static final String DOCUMENT = "{\"price\":1.50,\"tenth\":0.1}";

  @Test
  void everyMapperTheRuleReachesReadsADecimalExactlyAsWritten() throws Exception {
    for (ObjectMapper mapper :
        new ObjectMapper[] {
          JsonTrees.mapper(), JsonTrees.builder().build(), JsonTrees.applyTo(new ObjectMapper())
        }) {
      JsonNode tree = mapper.readTree(DOCUMENT);
      assertTrue(tree.get("price").isBigDecimal());
      assertEquals(new BigDecimal("1.50"), tree.get("price").decimalValue());
      assertEquals("1.50", mapper.writeValueAsString(tree.get("price")));
      assertEquals(new BigDecimal("0.1"), tree.get("tenth").decimalValue());
    }
  }

  @Test
  void aMapperWithoutTheRuleStillReadsADouble() throws Exception {
    assertFalse(new ObjectMapper().readTree(DOCUMENT).get("price").isBigDecimal());
  }
}
