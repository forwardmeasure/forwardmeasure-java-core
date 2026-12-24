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
package com.forwardmeasure.core.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.forwardmeasure.core.typeddata.PassThrough;
import com.forwardmeasure.openworkflow.common.model.Problem;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CanonicalJsonTest {
  /** Reads every digit as written, so that a test's spelling of a number is the one tested. */
  private static final ObjectMapper EXACT =
      JsonTrees.builder()
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
          .build();

  private static JsonNode tree(String json) throws Exception {
    return EXACT.readTree(json);
  }

  private static String canonical(String json) throws Exception {
    return CanonicalJson.text(tree(json));
  }

  /** A record of ours, as a caller without a generated model would digest one. */
  record Reading(String station, BigDecimal level, List<String> notes, String remark) {}

  @Test
  void membersAreSortedByNameAtEveryDepthAndArraysKeepTheirOrder() throws Exception {
    assertEquals("{\"a\":1,\"b\":2,\"c\":3}", canonical("{\"c\":3, \"a\":1, \"b\":2}"));
    assertEquals(
        "{\"a\":{\"x\":[{\"m\":1,\"n\":2},3],\"y\":true},\"z\":\"last\"}",
        canonical("{\"z\":\"last\",\"a\":{\"y\":true,\"x\":[{\"n\":2,\"m\":1},3]}}"));
    assertEquals("[3,1,2]", canonical("[3, 1, 2]"));
    // Code-point order: the letter beyond the basic plane sorts after U+FFFF, which a comparison
    // of UTF-16 code units would put the other way round.
    assertEquals(
        "{\"\uffff\":1,\"\ud83d\ude00\":2}", canonical("{\"\ud83d\ude00\":2,\"\uffff\":1}"));
    assertEquals("{\"A\":1,\"a\":2,\"aa\":3}", canonical("{\"aa\":3,\"a\":2,\"A\":1}"));
  }

  @Test
  void aNullMemberIsLeftOutAndANullElementStays() throws Exception {
    assertEquals("{\"a\":1}", canonical("{\"a\":1,\"b\":null}"));
    assertEquals("{}", canonical("{\"b\":null}"));
    assertEquals("{\"a\":[1,null,{}]}", canonical("{\"a\":[1,null,{\"c\":null}]}"));
    assertEquals(canonical("{\"a\":1}"), canonical("{\"b\":null,\"a\":1}"));
  }

  @Test
  void aNumberIsWrittenByItsValueNotItsSpelling() throws Exception {
    for (String one : List.of("1", "1.0", "1.00", "1e0", "10e-1", "0.1E1"))
      assertEquals("1", canonical(one), one);
    for (String zero : List.of("0", "0.0", "-0", "-0.0", "0e5", "0.000"))
      assertEquals("0", canonical(zero), zero);
    assertEquals("-12", canonical("-12.0"));
    assertEquals("1200", canonical("1.2e3"));
    assertEquals("100000000000000000000000", canonical("1E23"));
    assertEquals("0.1", canonical("0.10"));
    assertEquals("0.000001", canonical("1e-6"));
    assertEquals("-0.5", canonical("-5.0E-1"));
    // A decimal keeps every digit it states: none is lost through floating point.
    assertEquals("0.1234567890123456789012345", canonical("0.12345678901234567890123450"));
    assertEquals("123456789012345678901234567890", canonical("123456789012345678901234567890"));
    // A binary value is the shortest decimal that names it, not its binary expansion.
    assertEquals("0.1", CanonicalJson.text(JsonNodeFactory.instance.numberNode(0.1d)));
    assertEquals("0.1", CanonicalJson.text(JsonNodeFactory.instance.numberNode(0.1f)));
    assertEquals("3", CanonicalJson.text(JsonNodeFactory.instance.numberNode(3.0d)));
    assertEquals("7", CanonicalJson.text(JsonNodeFactory.instance.numberNode(7L)));
    assertThrows(
        IllegalArgumentException.class,
        () -> CanonicalJson.text(JsonNodeFactory.instance.numberNode(Double.NaN)));
    assertThrows(
        IllegalArgumentException.class,
        () -> CanonicalJson.text(JsonNodeFactory.instance.numberNode(Double.POSITIVE_INFINITY)));
  }

  @Test
  void textKeepsItsCharactersWithOnlyTheRequiredEscapesInUtf8() throws Exception {
    String text = "Jos\u00e9 \u6771\u4eac \ud83d\ude00 / <tag> 'single'";
    assertEquals("\"" + text + "\"", CanonicalJson.text(JsonNodeFactory.instance.textNode(text)));
    assertArrayEquals(
        ("\"" + text + "\"").getBytes(StandardCharsets.UTF_8),
        CanonicalJson.bytes(JsonNodeFactory.instance.textNode(text)));
    assertEquals(
        "\"quote \\\" backslash \\\\ \\b\\f\\n\\r\\t \\u0001 \\u001f\"",
        CanonicalJson.text(
            JsonNodeFactory.instance.textNode("quote \" backslash \\ \b\f\n\r\t \u0001 \u001f")));
    // An escape the JSON was written with is not part of the content.
    assertEquals(canonical("\"\\u00e9\\/\""), canonical("\"\u00e9/\""));
    assertEquals("{\"\u00e9\":\"\u00e9\"}", canonical("{\"\\u00e9\":\"\\u00e9\"}"));
  }

  @Test
  void theSameContentGivesTheSameDigestHoweverItsJsonWasWritten() throws Exception {
    String one =
        "{\"name\":\"Jos\u00e9\",\"amount\":10.50,\"tags\":[\"a\",\"b\"],"
            + "\"owner\":{\"id\":7,\"since\":null}}";
    String other =
        "{ \"owner\" : { \"id\" : 7.0 }, \"tags\" : [\"a\", \"b\"],\n"
            + "  \"amount\" : 1.05e1, \"name\" : \"Jos\\u00e9\" }";
    assertEquals(CanonicalJson.text(tree(one)), CanonicalJson.text(tree(other)));
    assertEquals(CanonicalJson.sha256(tree(one)), CanonicalJson.sha256(tree(other)));
    // The digest depends on the content: one value changed, one element moved, one member added.
    for (String changed :
        List.of(
            one.replace("10.50", "10.51"),
            one.replace("[\"a\",\"b\"]", "[\"b\",\"a\"]"),
            one.replace("\"id\":7", "\"id\":7,\"extra\":false")))
      assertNotEquals(
          CanonicalJson.sha256(tree(one)), CanonicalJson.sha256(tree(changed)), changed);
  }

  @Test
  void theDigestIsTheSha256OfTheBytesInLowerCaseHexadecimal() throws Exception {
    assertEquals("{}", canonical("{}"));
    // SHA-256 of the two bytes "{}", and of the empty array's "[]".
    assertEquals(
        "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a",
        CanonicalJson.sha256(tree("{}")));
    assertEquals(
        "4f53cda18c2baa0c0354bb5f9a3ecbe5ed12ab4d8e11ba873c2f11161202b945",
        CanonicalJson.sha256(tree("[]")));
  }

  @Test
  void aTypedValueIsDigestedAsItsContractWritesItAndAMapIsRefused() throws Exception {
    var reading = new Reading("north", new BigDecimal("2.50"), List.of("b", "a"), null);
    assertEquals(
        "{\"level\":2.5,\"notes\":[\"b\",\"a\"],\"station\":\"north\"}",
        CanonicalJson.text(reading));
    assertEquals(
        CanonicalJson.sha256(reading),
        CanonicalJson.sha256(
            tree("{\"station\":\"north\",\"notes\":[\"b\",\"a\"],\"level\":2.5,\"remark\":null}")));
    // A generated model, by its contract's member names; its optional list that defaults to empty
    // is omitted when empty (JsonInclude.Include.NON_EMPTY), and written when populated.
    assertEquals(
        "{\"detail\":\"Too large\",\"status\":413,\"title\":\"Refused\","
            + "\"type\":\"urn:forwardmeasure:platform:payload-too-large\"}",
        CanonicalJson.text(
            new Problem()
                .type("urn:forwardmeasure:platform:payload-too-large")
                .title("Refused")
                .status(413)
                .detail("Too large")));
    assertEquals(
        "{\"detail\":\"Too large\",\"status\":413,\"title\":\"Refused\","
            + "\"type\":\"urn:forwardmeasure:platform:payload-too-large\","
            + "\"violations\":[{\"code\":\"invalid_value\",\"field\":\"body\","
            + "\"message\":\"Too large\"}]}",
        CanonicalJson.text(
            new Problem()
                .type("urn:forwardmeasure:platform:payload-too-large")
                .title("Refused")
                .status(413)
                .detail("Too large")
                .addViolationsItem(
                    new com.forwardmeasure.openworkflow.common.model.Violation()
                        .field("body")
                        .code("invalid_value")
                        .message("Too large"))));
    assertThrows(IllegalArgumentException.class, () -> CanonicalJson.sha256(Map.of("a", 1)));
    assertThrows(NullPointerException.class, () -> CanonicalJson.sha256(null));
  }

  /** A record of ours with a member that holds free data. */
  record Step(
      String name, String note, @PassThrough("what the workflow's author wrote") JsonNode set) {}

  @Test
  void freeDataKeepsANullMemberAndAContractBodyLeavesItOut() throws Exception {
    // Free data: {"a": null} is not {}.
    assertEquals("{\"a\":null}", CanonicalJson.dataText(tree("{\"a\":null}")));
    assertEquals("{}", CanonicalJson.dataText(tree("{}")));
    assertNotEquals(
        CanonicalJson.dataSha256(tree("{\"a\":null}")), CanonicalJson.dataSha256(tree("{}")));
    // The tree of a contract body: unset and null mean the same.
    assertEquals(CanonicalJson.sha256(tree("{\"a\":null}")), CanonicalJson.sha256(tree("{}")));
    // Nested, and inside arrays.
    assertEquals(
        "{\"a\":{\"b\":null,\"c\":[null,{\"d\":null}]}}",
        CanonicalJson.dataText(tree("{\"a\":{\"c\":[null,{\"d\":null}],\"b\":null}}")));
    assertNotEquals(
        CanonicalJson.dataSha256(tree("{\"a\":[{\"d\":null}]}")),
        CanonicalJson.dataSha256(tree("{\"a\":[{}]}")));
    assertEquals(
        CanonicalJson.sha256(tree("{\"a\":[{\"d\":null}]}")),
        CanonicalJson.sha256(tree("{\"a\":[{}]}")));
    // Everything else is the same writer: order, numbers by value, text.
    assertEquals(
        "{\"a\":1,\"b\":0.5,\"z\":\"\u00e9\"}",
        CanonicalJson.dataText(tree("{\"z\":\"\\u00e9\",\"b\":5.0e-1,\"a\":1.00}")));
    assertEquals(
        CanonicalJson.dataSha256(tree("{\"n\":1,\"m\":[1.0,2]}")),
        CanonicalJson.dataSha256(tree("{\"m\":[1,2.00],\"n\":1.0}")));
  }

  @Test
  void aTypedValueLeavesItsUnsetMembersOutAndKeepsTheNullsOfTheDataItCarries() throws Exception {
    var withNull = new Step("set-a", null, tree("{\"a\":null}"));
    var withNothing = new Step("set-a", null, tree("{}"));
    // The typed member that is unset (note) is left out; the null the author wrote is kept.
    assertEquals("{\"name\":\"set-a\",\"set\":{\"a\":null}}", CanonicalJson.text(withNull));
    assertEquals("{\"name\":\"set-a\",\"set\":{}}", CanonicalJson.text(withNothing));
    assertNotEquals(CanonicalJson.sha256(withNull), CanonicalJson.sha256(withNothing));
    // Data that is itself null is not the same as no data.
    var isNull = new Step("set-a", null, JsonNodeFactory.instance.nullNode());
    var unset = new Step("set-a", null, null);
    assertEquals("{\"name\":\"set-a\",\"set\":null}", CanonicalJson.text(isNull));
    assertEquals("{\"name\":\"set-a\"}", CanonicalJson.text(unset));
  }

  /**
   * The vector every port of this class is tested with: the release publisher's {@code
   * canonical_json} (forwardmeasure-agent-ensemble) and the settings UI's {@code canonicalJson}
   * write these bytes and this digest too.
   */
  @Test
  void everyPortWritesTheSharedVectorAlike() throws Exception {
    String given =
        """
        {"z":[1.0,0.5,1E7,1.5E-7,-0.0,100,1E21],"a":{"x":"é\\u0001\\"\\\\\\n","n":null},\
        "😀":true,"é":false,"10":1,"9":2}\
        """;
    String canonical =
        """
        {"10":1,"9":2,"a":{"n":null,"x":"é\\u0001\\"\\\\\\n"},\
        "z":[1,0.5,10000000,0.00000015,0,100,1000000000000000000000],"é":false,"😀":true}\
        """;
    for (var mapper : List.of(EXACT, JsonTrees.mapper())) {
      JsonNode data = mapper.readTree(given);
      assertEquals(canonical, CanonicalJson.dataText(data));
      assertEquals(
          "b58de29591338054e9923b2103190dcd3a8ca185defcc903799f3867c5ac6f47",
          CanonicalJson.dataSha256(data));
    }
  }

  @Test
  void aLoneSurrogateIsRefusedNotReplaced() {
    var f = JsonNodeFactory.instance;
    assertThrows(
        IllegalArgumentException.class, () -> CanonicalJson.dataText(f.textNode("a\uD83D")));
    assertThrows(
        IllegalArgumentException.class,
        () -> CanonicalJson.dataText(f.objectNode().put("\uDE00", 1)));
    assertEquals("\"\uD83D\uDE00\"", CanonicalJson.dataText(f.textNode("\uD83D\uDE00")));
  }

  @Test
  void aListIsRefusedWithAReason() {
    var refused =
        assertThrows(IllegalArgumentException.class, () -> CanonicalJson.text(List.of("a", "b")));
    assertEquals(true, refused.getMessage().startsWith("A list has no contract"));
  }

  @Test
  void streamedBytesAndDigestsAreTheBytesWrittenWhole() throws Exception {
    var data =
        JsonTrees.mapper()
            .readTree(
                "{\"z\":[1.0,null,\"\u00e9\\u0001\"],\"a\":{\"n\":null,\"x\":1E+2},\"\ud83d\ude00\":true}");
    var out = new java.io.ByteArrayOutputStream();
    CanonicalJson.writeData(data, out);
    assertArrayEquals(CanonicalJson.dataBytes(data), out.toByteArray());
    assertEquals(Sha256.hex(CanonicalJson.dataBytes(data)), CanonicalJson.dataSha256(data));
    assertEquals(Sha256.hex(CanonicalJson.bytes(data)), CanonicalJson.sha256(data));
    assertEquals(
        "{\"a\":{\"n\":null,\"x\":100},\"z\":[1,null,\"\u00e9\\u0001\"],\"\ud83d\ude00\":true}",
        CanonicalJson.dataText(data));
  }
}
