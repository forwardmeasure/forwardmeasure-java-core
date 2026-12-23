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

import com.fasterxml.jackson.databind.JsonNode;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Objects;

/**
 * The one form a value is digested in, so that the same content always gives the same bytes,
 * however its JSON was ordered or its numbers were spelled.
 *
 * <p>There are two entries, and which one to use depends on what a null means in the value:
 *
 * <ul>
 *   <li>{@link #sha256(Object)}, {@link #text(Object)}, {@link #bytes(Object)}: for a value of
 *       ours, a generated model or a record, or the JSON tree of one. In a contract a member that
 *       is unset and a member that is null mean the same, so a null member is left out. A typed
 *       value may carry data: a member typed Object or JsonNode, or a list or map of them, holding
 *       what a person, a model or a workflow wrote. That data is written whole, as under the data
 *       entry, its nulls kept at every depth; data that is itself null is written as null, and a
 *       data member that is unset is left out. Given a tree, which cannot say which part is data,
 *       every null member is left out: digest a tree that holds data through the data entry.
 *   <li>{@link #dataSha256(JsonNode)}, {@link #dataText(JsonNode)}, {@link #dataBytes(JsonNode)}:
 *       for free data given as a tree, which a person, a model or a workflow wrote and no contract
 *       of ours shapes. There {@code {"a": null}} and {@code {}} are different data, so a null
 *       member is written as null.
 * </ul>
 *
 * <p>The rules both entries share:
 *
 * <ul>
 *   <li>A map built at the call site is refused: a body put together member by member has no
 *       contract. Digest a generated model, a record or a JSON tree.
 *   <li>An object's members are sorted by name, in code-point order, at every depth. An array keeps
 *       its order, and a null element of an array stays null.
 *   <li>A number is written by its value, not its spelling: 1, 1.0 and 1.00 give the same bytes. A
 *       whole value has no fraction and no exponent; any other is the shortest plain decimal, with
 *       no exponent and no trailing zeros. A decimal is never rounded through floating point. A
 *       value that is no number (NaN, an infinity) is refused.
 *   <li>Text is JSON text with only the escapes JSON requires (the quote, the backslash, and the
 *       characters below U+0020), in UTF-8. There is no whitespace between tokens.
 *   <li>The digest is the SHA-256 of those bytes, in lower-case hexadecimal.
 * </ul>
 */
public final class CanonicalJson {
  /** Names in code-point order, which differs from String's own order beyond the basic plane. */
  private static final Comparator<String> BY_CODE_POINT =
      (left, right) -> {
        int i = 0;
        int j = 0;
        while (i < left.length() && j < right.length()) {
          int a = left.codePointAt(i);
          int b = right.codePointAt(j);
          if (a != b) return Integer.compare(a, b);
          i += Character.charCount(a);
          j += Character.charCount(b);
        }
        return Integer.compare(left.length() - i, right.length() - j);
      };

  private CanonicalJson() {}

  /**
   * The canonical bytes of {@code value}, a generated model, a record or the tree of one.
   *
   * @throws IllegalArgumentException when {@code value} is a map or a collection, or holds what
   *     JSON cannot state
   */
  public static byte[] bytes(Object value) {
    return text(value).getBytes(StandardCharsets.UTF_8);
  }

  /** The canonical form of {@code value} as text; {@link #bytes} is this text in UTF-8. */
  public static String text(Object value) {
    var out = new StringBuilder();
    write(contract(value), out, false);
    return out.toString();
  }

  /** The SHA-256 of {@link #bytes}, in lower-case hexadecimal. */
  public static String sha256(Object value) {
    var digest = Sha256.digest();
    try (var out = new DigestOutputStream(OutputStream.nullOutputStream(), digest)) {
      stream(contract(value), out, false);
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  /** The canonical bytes of free data: as {@link #bytes}, but a null member is written. */
  public static byte[] dataBytes(JsonNode data) {
    return dataText(data).getBytes(StandardCharsets.UTF_8);
  }

  /** The canonical form of free data as text: as {@link #text}, but a null member is written. */
  public static String dataText(JsonNode data) {
    var out = new StringBuilder();
    write(Objects.requireNonNull(data, "data"), out, true);
    return out.toString();
  }

  /**
   * The SHA-256 of {@link #dataBytes}, in lower-case hexadecimal, computed as the bytes are written
   * so a document of any size is never held whole.
   */
  public static String dataSha256(JsonNode data) {
    var digest = Sha256.digest();
    try (var out = new DigestOutputStream(OutputStream.nullOutputStream(), digest)) {
      writeData(data, out);
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  /**
   * Writes {@link #dataBytes} of {@code data} to {@code out} as they are made, for a document too
   * large to hold twice. {@code out} is flushed, not closed.
   */
  public static void writeData(JsonNode data, OutputStream out) throws IOException {
    stream(Objects.requireNonNull(data, "data"), Objects.requireNonNull(out, "out"), true);
  }

  /** The tree a contract value is written from: a tree as given, a typed value with data marked. */
  private static JsonNode contract(Object value) {
    ContractJson.requireContract(value, "digest");
    // A tree: every null member is left out. A typed value: the same, except inside the data it
    // carries, which its writer has marked.
    return value instanceof JsonNode tree ? tree : ContractJson.writeMarkingData(value);
  }

  private static void stream(JsonNode node, OutputStream out, boolean nullMembers)
      throws IOException {
    var writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
    write(node, writer, nullMembers);
    writer.flush();
  }

  private static void write(JsonNode node, StringBuilder out, boolean nullMembers) {
    try {
      write(node, (Appendable) out, nullMembers);
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible); // A StringBuilder never fails to append.
    }
  }

  private static void write(JsonNode node, Appendable out, boolean nullMembers) throws IOException {
    if (!nullMembers && node.isObject() && node.size() == 1 && node.has(ContractJson.DATA)) {
      // The data a typed value carries: written whole, its nulls kept.
      write(node.get(ContractJson.DATA), out, true);
      return;
    }
    if (node.isObject()) {
      var names = new ArrayList<String>();
      node.fieldNames().forEachRemaining(names::add);
      names.sort(BY_CODE_POINT);
      out.append('{');
      boolean first = true;
      for (String name : names) {
        JsonNode member = node.get(name);
        if (member == null || member.isMissingNode() || (member.isNull() && !nullMembers)) continue;
        if (!first) out.append(',');
        first = false;
        text(name, out);
        out.append(':');
        write(member, out, nullMembers);
      }
      out.append('}');
    } else if (node.isArray()) {
      out.append('[');
      for (int i = 0; i < node.size(); i++) {
        if (i > 0) out.append(',');
        write(node.get(i), out, nullMembers);
      }
      out.append(']');
    } else if (node.isNull()) out.append("null");
    else if (node.isBoolean()) out.append(node.booleanValue() ? "true" : "false");
    else if (node.isNumber()) number(node, out);
    else if (node.isTextual()) text(node.textValue(), out);
    else
      throw new IllegalArgumentException(
          "JSON cannot state a value of kind " + node.getNodeType() + " canonically");
  }

  private static void number(JsonNode node, Appendable out) throws IOException {
    BigDecimal value;
    if (node.isFloat() || node.isDouble()) {
      double binary = node.doubleValue();
      if (Double.isNaN(binary) || Double.isInfinite(binary))
        throw new IllegalArgumentException("JSON cannot state " + node.asText() + " as a number");
      // The shortest decimal that names this binary value, never its binary expansion.
      value = new BigDecimal(node.isFloat() ? Float.toString(node.floatValue()) : node.asText());
    } else value = node.decimalValue();
    if (value.signum() == 0) {
      out.append('0');
      return;
    }
    value = value.stripTrailingZeros();
    out.append(value.scale() <= 0 ? value.toBigIntegerExact().toString() : value.toPlainString());
  }

  /**
   * Text as JSON states it. A lone surrogate is refused: UTF-8 cannot carry it, and writing a
   * replacement for it would give two different texts the same bytes.
   */
  private static void text(String text, Appendable out) throws IOException {
    out.append('"');
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isSurrogate(c)) {
        if (Character.isHighSurrogate(c)
            && i + 1 < text.length()
            && Character.isLowSurrogate(text.charAt(i + 1))) {
          out.append(c).append(text.charAt(++i));
          continue;
        }
        throw new IllegalArgumentException(
            "JSON text holds a lone surrogate (U+"
                + Integer.toHexString(c).toUpperCase(java.util.Locale.ROOT)
                + ") at index "
                + i
                + ", which UTF-8 cannot carry");
      }
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
          else out.append(c);
        }
      }
    }
    out.append('"');
  }
}
