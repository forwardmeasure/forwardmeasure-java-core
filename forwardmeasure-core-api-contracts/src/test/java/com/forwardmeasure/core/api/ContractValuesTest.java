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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.forwardmeasure.core.api.model.ScoringDefaults;
import com.forwardmeasure.core.api.model.SlotOverride;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A contract's number is its value: 0.70 is 0.7, wherever it sits. */
class ContractValuesTest {
  private static SlotOverride slot(String support) {
    return new SlotOverride().equalSupport(new BigDecimal(support));
  }

  @Test
  void aGeneratedModelComparesItsNumbersByValue() {
    assertEquals(slot("0.70"), slot("0.7"));
    assertEquals(slot("0.70").hashCode(), slot("0.7").hashCode());
    assertEquals(slot("0"), slot("0.000"));
    assertEquals(slot("0").hashCode(), slot("0.000").hashCode());
    assertNotEquals(slot("0.70"), slot("0.71"));
  }

  @Test
  void aNumberInAMapOrAListIsByValueToo() {
    var written =
        new ScoringDefaults()
            .weights(new java.util.HashMap<>(Map.of("name", new BigDecimal("2.50"))));
    var read =
        new ScoringDefaults()
            .weights(new java.util.HashMap<>(Map.of("name", new BigDecimal("2.5"))));
    assertEquals(written, read);
    assertEquals(written.hashCode(), read.hashCode());
    assertEquals(
        true,
        ContractValues.equal(
            List.of(new BigDecimal("1.0"), slot("0.70")),
            List.of(new BigDecimal("1"), slot("0.7"))));
    assertEquals(
        true, ContractValues.equal(Set.of(new BigDecimal("3.00")), Set.of(new BigDecimal("3"))));
    assertEquals(
        ContractValues.hashOf(Set.of(new BigDecimal("3.00"))),
        ContractValues.hashOf(Set.of(new BigDecimal("3"))));
  }

  @Test
  void aModelWrittenAsJsonKeepsItsNumbersEqualByValue() {
    var tree = ContractJson.write(slot("0.70"));
    var other = ContractJson.write(slot("0.7"));
    assertEquals(true, ContractValues.equal(tree, other));
    assertEquals(ContractValues.hashOf(tree), ContractValues.hashOf(other));
    assertEquals(false, ContractValues.equal(tree, ContractJson.write(slot("0.71"))));
  }

  /**
   * A model's copied list, set or map answers whether it holds a null and refuses changes, empty or
   * not: the JDK's List.of(), Set.of() and Map.of() throw on that question, so an empty copy is
   * never one of them (a usage fact's empty iteration failed its checks that way).
   */
  @Test
  void anEmptyCopyAnswersWhetherItHoldsANull() {
    for (List<String> list :
        List.of(
            ContractValues.copyList(List.<String>of(), "list"),
            ContractValues.copyNullableList(List.<String>of()),
            ContractValues.copyList(List.of("a"), "list"))) {
      assertFalse(list.contains(null));
      assertEquals(-1, list.indexOf(null));
      assertThrows(UnsupportedOperationException.class, list::clear);
    }
    for (Set<String> set :
        List.of(
            ContractValues.copySet(Set.<String>of(), "set"),
            ContractValues.copyNullableSet(Set.<String>of()),
            ContractValues.copySet(Set.of("a"), "set"))) assertFalse(set.contains(null));
    for (Map<String, String> map :
        List.of(
            ContractValues.copyMap(Map.<String, String>of(), "map"),
            ContractValues.copyNullableMap(Map.<String, String>of()),
            ContractValues.copyMap(Map.of("a", "b"), "map"))) {
      assertFalse(map.containsKey(null));
      assertFalse(map.containsValue(null));
    }
  }
}
