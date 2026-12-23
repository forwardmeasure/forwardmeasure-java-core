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
package com.forwardmeasure.platform.typeddata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.EvaluationResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TypedDataRulesTest {

  /** Typed data, and what the rule leaves alone. */
  static final class Typed {
    private static final Object LOCK = new Object();
    private String name;
    private List<String> names;
    private Map<String, Integer> counts;
    private Class<?> kind;
    private Supplier<Object> later;

    @PassThrough("the model provider's raw reply")
    private JsonNode reply;
  }

  record TypedRecord(String id, List<Long> values) {}

  static final class Untyped {
    private JsonNode tree;
    private ObjectNode object;
    private Object anything;
    private Map<String, Object> map;
    private Map<String, ?> wildcard;
    private List<Map<String, Object>> rows;
    private Optional<JsonNode> maybe;
    private JsonNode[] trees;
  }

  record UntypedRecord(String id, Map<String, Object> requestParameters) {}

  record PassedRecord(@PassThrough("third-party document") JsonNode document) {}

  /** A generated model: held to the same rule. */
  static final class GeneratedModel {
    private JsonNode tree;

    @PassThrough("the workflow author's input")
    private Object input;
  }

  /** A framework's compile-time class, named as Micronaut names its bean definitions. */
  static final class $Bean$Definition {
    private Object definition;

    /** Its nested classes, named as Micronaut names an intercepted bean. */
    static final class Intercepted {
      private Object target;
    }
  }

  private static final JavaClasses CLASSES =
      new ClassFileImporter()
          .importClasses(
              Typed.class,
              TypedRecord.class,
              Untyped.class,
              UntypedRecord.class,
              PassedRecord.class,
              GeneratedModel.class,
              $Bean$Definition.class,
              $Bean$Definition.Intercepted.class);

  private static List<String> violations() {
    EvaluationResult result = TypedDataRules.ourDataIsTyped().evaluate(CLASSES);
    return result.getFailureReport().getDetails();
  }

  @Test
  void everyFieldHoldingUntypedDataIsReportedAndNothingElse() {
    List<String> found = violations();
    for (String field :
        List.of(
            "Untyped.tree",
            "Untyped.object",
            "Untyped.anything",
            "Untyped.map",
            "Untyped.wildcard",
            "Untyped.rows",
            "Untyped.maybe",
            "Untyped.trees",
            "UntypedRecord.requestParameters",
            "GeneratedModel.tree"))
      assertTrue(found.stream().anyMatch(line -> line.contains(field + " holds")), field);
    assertEquals(10, found.size(), String.join("\n", found));
    assertFalse(found.stream().anyMatch(line -> line.contains("$Typed.")), "typed data passes");
    assertFalse(found.stream().anyMatch(line -> line.contains("PassedRecord")), "@PassThrough");
    assertFalse(
        found.stream().anyMatch(line -> line.contains("GeneratedModel.input ")),
        "a generated field the specification marks @PassThrough");
    assertFalse(
        found.stream().anyMatch(line -> line.contains("$Bean$Definition")),
        "a framework's compile-time class");
  }

  @Test
  void resourcesAloneCannotPassForCompiledProductionClasses(@TempDir Path repository)
      throws IOException {
    Path module = repository.resolve("library");
    Path sources = Files.createDirectories(module.resolve("src/main/java"));
    Files.writeString(sources.resolve("Entry.java"), "class Entry { Object value; }");
    Path classes = Files.createDirectories(module.resolve("target/classes"));
    Files.writeString(classes.resolve("application.yaml"), "enabled: true");

    var failure =
        assertThrows(
            IllegalStateException.class, () -> TypedDataRules.assertOurDataIsTyped(repository));
    assertTrue(failure.getMessage().contains(module.toString()), failure::getMessage);
  }

  @Test
  void generatedOnlyModulesAlsoNeedBytecode(@TempDir Path repository) throws IOException {
    Path module = repository.resolve("generated-models");
    Path sources = Files.createDirectories(module.resolve("target/generated-sources/openapi"));
    Files.writeString(sources.resolve("Model.java"), "class Model {}");
    Files.createDirectories(module.resolve("target/classes"));

    var failure =
        assertThrows(
            IllegalStateException.class, () -> TypedDataRules.assertOurDataIsTyped(repository));
    assertTrue(failure.getMessage().contains(module.toString()), failure::getMessage);
  }

  static final class ArrayFields<T> {
    T[] callerElements;
    Map<String, Object>[][] documents;
    List<String>[] names;
    Object[] unspecified;
  }

  @Test
  void arraysKeepTheirDeclaredComponentType() {
    var fields = new ClassFileImporter().importClasses(ArrayFields.class).get(ArrayFields.class);
    assertNull(TypedDataRules.untyped(fields.getField("callerElements").getType(), false));
    assertNull(TypedDataRules.untyped(fields.getField("names").getType(), false));
    assertEquals(
        "Map of Object", TypedDataRules.untyped(fields.getField("documents").getType(), false));
    assertEquals("Object", TypedDataRules.untyped(fields.getField("unspecified").getType(), false));
  }

  @Test
  void anUntypedElementNamesItsContainer() {
    var rows =
        new ClassFileImporter()
            .importClasses(Untyped.class)
            .get(Untyped.class)
            .getField("rows")
            .getType();
    assertEquals("List of Map of Object", TypedDataRules.untyped(rows, false));
  }
}
