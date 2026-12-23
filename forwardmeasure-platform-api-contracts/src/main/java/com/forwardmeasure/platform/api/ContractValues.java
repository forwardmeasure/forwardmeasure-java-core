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

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Equality of contract values by what they say: a number is its value, so 0.70 equals 0.7, at any
 * depth (in a list, a set, a map or a JSON tree). Java's own {@link BigDecimal#equals} also
 * compares how a number is written (its scale), and a JSON tree's decimal node inherits that; a
 * contract means the number, not its spelling. Every generated model's {@code equals} and {@code
 * hashCode} use this class, so two models equal here hash alike.
 */
public final class ContractValues {
  /** Two JSON values: numbers by value, anything else as Jackson compares it. */
  private static final Comparator<JsonNode> NODES =
      (a, b) ->
          a.isNumber() && b.isNumber()
              ? a.decimalValue().compareTo(b.decimalValue())
              : a.equals(b) ? 0 : 1;

  private ContractValues() {}

  /** Whether {@code a} and {@code b} hold the same value. */
  public static boolean equal(Object a, Object b) {
    if (a == b) return true;
    if (a == null || b == null) return false;
    if (a instanceof BigDecimal x && b instanceof BigDecimal y) return x.compareTo(y) == 0;
    if (a instanceof JsonNode x && b instanceof JsonNode y) return x.equals(NODES, y);
    if (a instanceof byte[] x && b instanceof byte[] y) return Arrays.equals(x, y);
    if (a instanceof List<?> x && b instanceof List<?> y) return lists(x, y);
    if (a instanceof Set<?> x && b instanceof Set<?> y) return sets(x, y);
    if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) return maps(x, y);
    return a.equals(b);
  }

  /** The hash of {@code values} together, alike for values {@link #equal} calls the same. */
  public static int hash(Object... values) {
    if (values == null) return 0;
    int hash = 1;
    for (Object value : values) hash = 31 * hash + hashOf(value);
    return hash;
  }

  /** The hash of one value, alike for values {@link #equal} calls the same. */
  public static int hashOf(Object value) {
    if (value == null) return 0;
    if (value instanceof BigDecimal number) return number(number);
    if (value instanceof JsonNode tree) return tree(tree);
    if (value instanceof byte[] bytes) return Arrays.hashCode(bytes);
    if (value instanceof List<?> list) {
      int hash = 1;
      for (Object item : list) hash = 31 * hash + hashOf(item);
      return hash;
    }
    if (value instanceof Set<?> set) return unordered(set);
    if (value instanceof Map<?, ?> map) {
      int hash = 0;
      for (Map.Entry<?, ?> entry : map.entrySet())
        hash += hashOf(entry.getKey()) ^ hashOf(entry.getValue());
      return hash;
    }
    return value.hashCode();
  }

  private static boolean lists(List<?> a, List<?> b) {
    if (a.size() != b.size()) return false;
    Iterator<?> x = a.iterator();
    Iterator<?> y = b.iterator();
    while (x.hasNext()) if (!equal(x.next(), y.next())) return false;
    return true;
  }

  /** Every member of one has an equal member in the other: a set of decimals is by value too. */
  private static boolean sets(Set<?> a, Set<?> b) {
    return a.size() == b.size() && containsAll(a, b) && containsAll(b, a);
  }

  private static boolean containsAll(Collection<?> a, Collection<?> b) {
    for (Object x : b) {
      boolean found = false;
      for (Object y : a)
        if (equal(x, y)) {
          found = true;
          break;
        }
      if (!found) return false;
    }
    return true;
  }

  private static boolean maps(Map<?, ?> a, Map<?, ?> b) {
    if (a.size() != b.size()) return false;
    for (Map.Entry<?, ?> entry : a.entrySet()) {
      if (!b.containsKey(entry.getKey())) return false;
      if (!equal(entry.getValue(), b.get(entry.getKey()))) return false;
    }
    return true;
  }

  private static int unordered(Collection<?> values) {
    int hash = 0;
    for (Object value : values) hash += hashOf(value);
    return hash;
  }

  /** A number's hash by its value: 0.70 and 0.7 (and 7 and 7.0) hash alike. */
  private static int number(BigDecimal number) {
    return number.signum() == 0 ? 0 : number.stripTrailingZeros().hashCode();
  }

  private static int tree(JsonNode tree) {
    if (tree.isNumber()) return number(tree.decimalValue());
    if (tree.isObject()) {
      int hash = 0;
      for (Map.Entry<String, JsonNode> member : tree.properties())
        hash += member.getKey().hashCode() ^ tree(member.getValue());
      return hash;
    }
    if (tree.isArray()) {
      int hash = 1;
      for (JsonNode item : tree) hash = 31 * hash + tree(item);
      return hash;
    }
    return Objects.hashCode(tree);
  }
}
