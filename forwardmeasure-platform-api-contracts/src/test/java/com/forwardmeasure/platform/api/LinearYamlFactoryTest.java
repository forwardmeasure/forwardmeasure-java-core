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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.JacksonYAMLParseException;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;

class LinearYamlFactoryTest {
  private static final ObjectMapper STOCK =
      new ObjectMapper(new YAMLFactory().rebuild().loaderOptions(limit(64 * 1024 * 1024)).build());
  private static final ObjectMapper LINEAR =
      new ObjectMapper(
          new LinearYamlFactory(
              new YAMLFactory().rebuild().loaderOptions(limit(64 * 1024 * 1024))));

  @Test
  void readsEveryDocumentExactlyAsTheStockReaderDoes() throws Exception {
    for (String document :
        List.of(
            "---\n",
            "# only a comment\n",
            "a: 1\n",
            "a: [1, 2, {b: 'x', c: \"y\\n\"}]\nd: |\n  l1\n  l2\ne: >\n  f1\n  f2\n",
            "k: &x {a: 1}\nm: *x\n",
            "\uFEFFa: \u00e9\nb: \uD83D\uDE00\n",
            "a: 1\r\nb: 2\r\n",
            "x:\n  - 1\n  -\n    y: z\n")) {
      assertEquals(STOCK.readTree(document), LINEAR.readTree(document), document);
    }
    assertEquals(
        STOCK.readerFor(JsonNode.class).readValues("a: 1\n---\nb: 2\n").readAll(),
        LINEAR.readerFor(JsonNode.class).readValues("a: 1\n---\nb: 2\n").readAll());
  }

  @Test
  void readsPlainScalarsByTheYaml12CoreSchema() throws Exception {
    JsonNode read =
        LINEAR.readTree(
            "on: on\n"
                + "yes: yes\n"
                + "no: NO\n"
                + "n: n\n"
                + "oct: 0777\n"
                + "oct12: 0o17\n"
                + "hex: 0x1F\n"
                + "neg: -007\n"
                + "zero: 0\n"
                + "bin: 0b11\n"
                + "sep: 1_000\n"
                + "sexa: 1:30\n"
                + "flt: -1.5e3\n"
                + "lead: .5\n"
                + "t: True\n"
                + "f: FALSE\n"
                + "nul: ~\n"
                + "none:\n"
                + "quoted: 'true'\n"
                + "qn: \"0777\"\n"
                + "block: |\n"
                + "  12\n");
    assertEquals(
        new ObjectMapper()
            .readTree(
                "{\"on\":\"on\",\"yes\":\"yes\",\"no\":\"NO\",\"n\":\"n\",\"oct\":777,\"oct12\":15,"
                    + "\"hex\":31,\"neg\":-7,\"zero\":0,\"bin\":\"0b11\",\"sep\":\"1_000\","
                    + "\"sexa\":\"1:30\",\"flt\":-1.5e3,\"lead\":0.5,\"t\":true,\"f\":false,"
                    + "\"nul\":null,\"none\":null,\"quoted\":\"true\",\"qn\":\"0777\","
                    + "\"block\":\"12\\n\"}"),
        read);
  }

  @Test
  void reportsMalformedDocumentsAsTheStockReaderDoes() {
    for (String document : List.of("a: [1, 2\nb: 3\n", "a: b: c\n", "key: 'unterminated\n")) {
      var stock = assertThrows(JacksonYAMLParseException.class, () -> STOCK.readTree(document));
      var linear = assertThrows(JacksonYAMLParseException.class, () -> LINEAR.readTree(document));
      assertEquals(stock.getOriginalMessage(), linear.getOriginalMessage(), document);
      assertEquals(stock.getLocation().getLineNr(), linear.getLocation().getLineNr(), document);
      assertEquals(stock.getLocation().getColumnNr(), linear.getLocation().getColumnNr(), document);
    }
    var nonPrintable =
        assertThrows(JacksonYAMLParseException.class, () -> LINEAR.readTree("k: \u0001\n"));
    assertTrue(nonPrintable.getMessage().contains("special characters are not allowed"));
  }

  @Test
  void aLongUnbrokenValueParsesInLinearTime() throws Exception {
    // One 8 MB plain scalar: the stock reader copies its pending window every 1 KiB it reads and
    // takes ~15 s here; read whole, it takes well under a second.
    String value = "x".repeat(8_000_000);
    long started = System.nanoTime();
    JsonNode parsed = LINEAR.readTree("a: " + value + "\n");
    Duration took = Duration.ofNanos(System.nanoTime() - started);
    assertEquals(value.length(), parsed.get("a").asText().length());
    assertTrue(took.compareTo(Duration.ofSeconds(5)) < 0, "took " + took);
  }

  @Test
  void stillRefusesADocumentOverTheCodePointLimit() {
    var limited =
        new ObjectMapper(
            new LinearYamlFactory(new YAMLFactory().rebuild().loaderOptions(limit(1000))));
    var refused =
        assertThrows(Exception.class, () -> limited.readTree("a: " + "x".repeat(5000) + "\n"));
    assertTrue(refused.getMessage().contains("exceeds the limit"), refused.getMessage());
  }

  private static LoaderOptions limit(int codePoints) {
    LoaderOptions options = new LoaderOptions();
    options.setCodePointLimit(codePoints);
    return options;
  }
}
