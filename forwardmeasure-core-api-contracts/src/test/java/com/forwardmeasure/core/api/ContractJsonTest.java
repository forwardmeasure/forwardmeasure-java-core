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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.forwardmeasure.core.typeddata.PassThrough;
import com.forwardmeasure.openworkflow.common.model.Problem;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContractJsonTest {
  @Test
  void aSingleValueIsWrittenAsItsContractSpellsIt() {
    assertEquals(
        "anthropic-messages",
        ContractJson.text(com.forwardmeasure.core.api.model.ModelWireFormat.ANTHROPIC_MESSAGES));
    assertEquals(
        "2026-12-21T15:30:00.5-05:00",
        ContractJson.text(java.time.OffsetDateTime.parse("2026-12-21T15:30:00.500-05:00")));
    assertEquals("2026-12-21", ContractJson.text(java.time.LocalDate.parse("2026-12-21")));
    assertNull(ContractJson.text(null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ContractJson.text(
                new Problem()
                    .type("urn:forwardmeasure:platform:not-found")
                    .title("Gone")
                    .status(404)));
    assertThrows(IllegalArgumentException.class, () -> ContractJson.text(List.of("a")));
  }

  @Test
  void onlyAModelARecordOrATreeIsWrittenAndItsBytesReadBack() {
    var problem =
        new Problem()
            .type("urn:forwardmeasure:platform:not-found")
            .title("Gone")
            .status(404)
            .detail("No such item");
    assertEquals(problem, ContractJson.read(ContractJson.bytes(problem), Problem.class));
    for (Object untyped : List.of(Map.of("a", 1), List.of(1), new int[] {1}, "text", 7))
      assertThrows(IllegalArgumentException.class, () -> ContractJson.bytes(untyped), "" + untyped);
    assertThrows(IllegalArgumentException.class, () -> ContractJson.writeWithNulls(Map.of()));
    assertThrows(IllegalArgumentException.class, () -> CanonicalJson.sha256(List.of()));
    assertThrows(IllegalArgumentException.class, () -> JsonTrees.read("{} {}".getBytes()));
    assertEquals(
        "[1,null]",
        new String(
            JsonTrees.bytes(JsonTrees.read("[1,null]".getBytes())),
            java.nio.charset.StandardCharsets.UTF_8));
  }

  private static final ObjectMapper EXACT =
      JsonTrees.builder()
          .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .disable(
              com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
          .build();
  private static final ObjectMapper JSON = JsonTrees.mapper();

  /** A model of the shape the generator gives one. */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public static final class Model {
    private Integer pageSize;
    private String text;
    private Date dueAt;

    @PassThrough("The author's value")
    private Object value;

    public Integer getPageSize() {
      return pageSize;
    }

    public void setPageSize(Integer pageSize) {
      this.pageSize = pageSize;
    }

    public String getText() {
      return text;
    }

    public void setText(String text) {
      this.text = text;
    }

    public Date getDueAt() {
      return dueAt;
    }

    public void setDueAt(Date dueAt) {
      this.dueAt = dueAt;
    }

    public Object getValue() {
      return value;
    }

    public void setValue(Object value) {
      this.value = value;
    }
  }

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  record Row(String rowId) {}

  @Test
  void aMemberIsNamedByItsGetter() {
    assertEquals("page_size", ContractJson.name(Model::getPageSize));
    assertEquals("row_id", ContractJson.name(Row::rowId));
    assertEquals("title", ContractJson.name(Problem::getTitle));
    assertThrows(
        IllegalArgumentException.class, () -> ContractJson.name((Model model) -> model.getText()));
    assertTrue(ContractJson.names(Model.class).contains("due_at"));
  }

  @Test
  void whatTheModelDoesNotSetIsLeftOut() {
    var model = new Model();
    model.setPageSize(3);
    assertEquals(Map.of("page_size", 3), ContractJson.members(model));
    assertEquals(4, ContractJson.writeWithNulls(model).size());
    assertEquals(3, ContractJson.fromMembers(Map.of("page_size", 3), Model.class).getPageSize());
  }

  @Test
  void anAuthorsValueIsCarriedAsTheNodeItIs() throws Exception {
    JsonNode value = JSON.readTree("{\"n\":1.10,\"none\":null}");
    JsonNode body = JsonNodeFactory.instance.objectNode().set("value", value);
    Model model = ContractJson.read(body, Model.class);
    assertSame(value, model.getValue());
    assertEquals("{\"value\":" + value + "}", ContractJson.write(model).toString());
  }

  /** A digest is taken of the bytes: 1.0 written back as 1 would be another document. */
  @Test
  void aDecimalStaysExactlyAsItIsWritten() throws Exception {
    for (String number : List.of("1.0", "1.10", "0.00", "100.0", "12345678901234567890.50")) {
      String written = "{\"value\":{\"n\":" + number + ",\"list\":[" + number + "]}}";
      JsonNode body = EXACT.readTree(written);
      Model model = ContractJson.read(body, Model.class);
      assertEquals(written, ContractJson.write(model).toString());
      assertEquals(
          written, ContractJson.merge(JsonNodeFactory.instance.objectNode(), model).toString());
      var members = ContractJson.members(model);
      assertEquals(
          written, ContractJson.write(ContractJson.fromMembers(members, Model.class)).toString());
      assertEquals(
          new java.math.BigDecimal(number),
          ((Map<?, ?>) members.get("value")).get("n"),
          "a store that keeps a map keeps the number");
    }
  }

  @Test
  void aTimestampKeepsItsPrecision() {
    var model = new Model();
    model.setDueAt(Timestamp.from(Instant.parse("2026-12-17T10:00:00.123456Z")));
    var written = ContractJson.write(model);
    assertEquals("2026-12-17T10:00:00.123456Z", written.get("due_at").textValue());
    assertEquals(
        Instant.parse("2026-12-17T10:00:00.123456Z"),
        ContractJson.read(written, Model.class).getDueAt().toInstant());
  }

  @Test
  void aStrictReadRefusesWhatTheContractDoesNotName() throws Exception {
    JsonNode more = JSON.readTree("{\"text\":\"a\",\"later\":1}");
    assertThrows(IllegalArgumentException.class, () -> ContractJson.read(more, Model.class));
    assertEquals("a", ContractJson.readKnown(more, Model.class).getText());
    JsonNode number = JSON.readTree("{\"text\":1}");
    assertThrows(IllegalArgumentException.class, () -> ContractJson.readKnown(number, Model.class));
  }

  /** A generated model refuses an undeclared member by itself, whatever its mapper is told. */
  @Test
  void aTolerantReadPassesOverWhatAClosedGeneratedModelDoesNotName() throws Exception {
    var later =
        JSON.readTree(
            """
            {"minimum":{"value_type":"integer","value_integer":2,"added_later":1},"added_later":{}}
            """);
    var read = ContractJson.readKnown(later, com.forwardmeasure.core.api.model.SettingRange.class);
    assertEquals(
        new com.forwardmeasure.core.api.model.IntegerValue().valueInteger(2L), read.getMinimum());
    assertThrows(
        IllegalArgumentException.class,
        () -> ContractJson.read(later, com.forwardmeasure.core.api.model.SettingRange.class));
  }

  @Test
  void whatAnAuthorGaveIsConvertedOnlyWhenItHoldsTheValue() throws Exception {
    Model given =
        ContractJson.readGiven(JSON.readTree("{\"page_size\":\"3\",\"text\":0.5}"), Model.class);
    assertEquals(3, given.getPageSize());
    assertEquals("0.5", given.getText());
    assertNull(ContractJson.readGiven(JSON.readTree("{}"), Model.class).getPageSize());
    JsonNode wrong = JSON.readTree("{\"page_size\":\"three\"}");
    assertThrows(IllegalArgumentException.class, () -> ContractJson.readGiven(wrong, Model.class));
    assertFalse(ContractJson.write(given).has("value"));
  }

  /** A body whose constructor requires the member that holds an author's data. */
  public static final class Started {
    private final String id;
    private Object input;

    @com.fasterxml.jackson.annotation.JsonCreator
    Started(
        @com.fasterxml.jackson.annotation.JsonProperty(required = true, value = "id") String id,
        @com.fasterxml.jackson.annotation.JsonProperty(required = true, value = "input")
            Object input) {
      this.id = id;
      this.input = input;
    }

    @com.fasterxml.jackson.annotation.JsonProperty("id")
    public String getId() {
      return id;
    }

    @com.fasterxml.jackson.annotation.JsonProperty("input")
    public Object getInput() {
      return input;
    }

    @com.fasterxml.jackson.annotation.JsonProperty("input")
    public void setInput(Object input) {
      this.input = input;
    }
  }

  @Test
  void aBodyWhoseConstructorRequiresTheAuthorsDataIsReadWithThatDataAsGiven() throws Exception {
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var given = mapper.readTree("{\"id\":\"a\",\"input\":{\"b\":null,\"a\":1.0}}");
    for (var read :
        java.util.List.of(
            ContractJson.read(given, Started.class),
            ContractJson.readKnown(given, Started.class))) {
      assertEquals("a", read.getId());
      assertEquals(given.get("input"), read.getInput());
      assertEquals(given, ContractJson.writeWithNulls(read));
    }
    // Data that is an empty object, and data that is null, are present; data left out is refused.
    assertEquals(
        mapper.readTree("{}"),
        ContractJson.read(mapper.readTree("{\"id\":\"a\",\"input\":{}}"), Started.class)
            .getInput());
    assertTrue(
        ((com.fasterxml.jackson.databind.JsonNode)
                ContractJson.read(mapper.readTree("{\"id\":\"a\",\"input\":null}"), Started.class)
                    .getInput())
            .isNull());
    assertThrows(
        IllegalArgumentException.class,
        () -> ContractJson.read(mapper.readTree("{\"id\":\"a\"}"), Started.class));
  }
}
