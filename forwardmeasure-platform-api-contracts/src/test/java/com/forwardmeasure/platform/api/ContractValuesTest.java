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
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.forwardmeasure.platform.api.model.ScoringDefaults;
import com.forwardmeasure.platform.api.model.SlotOverride;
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
}
