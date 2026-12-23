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

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The naming guard: a hand-written class that Jackson writes or reads as JSON names every member in
 * snake_case, as every generated model does. A class is taken as JSON when it, a field, a method or
 * a constructor of it carries a Jackson annotation; a class generated into {@code
 * target/generated-sources} is not checked here (its specification's own checks name it).
 *
 * <p>A member is named by its {@code @JsonProperty}, else by its field under the class's
 * {@code @JsonNaming}; with neither, a field of more than one word would be written in camelCase. A
 * class written as one value ({@code @JsonValue}) has no members of its own. A class that must keep
 * another spelling (a body that is not ours) is listed in the repository's exceptions file with its
 * reason; an entry that no longer applies fails the check too.
 */
public final class JsonNamingRules {
  private static final String JACKSON = "com.fasterxml.jackson.";
  private static final String PROPERTY = "com.fasterxml.jackson.annotation.JsonProperty";
  private static final String VALUE = "com.fasterxml.jackson.annotation.JsonValue";
  private static final String IGNORE = "com.fasterxml.jackson.annotation.JsonIgnore";
  private static final String NAMING = "com.fasterxml.jackson.databind.annotation.JsonNaming";
  private static final String SNAKE_CASE = "SnakeCaseStrategy";

  private JsonNamingRules() {}

  /**
   * Fails when a hand-written JSON class of the repository names a member other than in snake_case
   * and is not listed, or when a listed class no longer needs its entry.
   *
   * @param repository the repository's root
   * @param exceptions a file of lines {@code class name<TAB>reason}; lines starting with # and
   *     empty lines are passed over
   */
  public static void assertHandWrittenJsonIsSnakeCase(Path repository, Path exceptions) {
    Map<String, String> allowed = allowed(exceptions);
    Map<String, List<String>> found = violations(repository);
    List<String> problems = new ArrayList<>();
    found.forEach(
        (type, members) -> {
          if (!allowed.containsKey(type))
            problems.add(type + " names JSON members outside snake_case: " + members);
        });
    for (String type : allowed.keySet())
      if (!found.containsKey(type))
        problems.add(type + " names every member in snake_case now: remove its entry");
    if (!problems.isEmpty())
      throw new AssertionError(
          "Hand-written JSON classes must name their members in snake_case:\n"
              + String.join("\n", problems));
  }

  /** Each hand-written JSON class of the repository with the members it names otherwise. */
  public static Map<String, List<String>> violations(Path repository) {
    Map<String, List<String>> found = new TreeMap<>();
    for (Path module : TypedDataRules.modules(repository)) {
      Path sources = module.resolve("src/main/java");
      Path compiled = module.resolve("target/classes");
      if (!Files.isDirectory(sources)) continue;
      if (!Files.isDirectory(compiled))
        throw new IllegalStateException(
            module + " has production Java sources but no target/classes: compile it first");
      JavaClasses imported = new ClassFileImporter().importPath(compiled);
      for (JavaClass type : imported) {
        if (!handWritten(sources, type) || !json(type) || writtenAsOneValue(type)) continue;
        List<String> members = otherwiseNamed(type);
        if (!members.isEmpty()) found.put(type.getName(), members);
      }
    }
    return found;
  }

  private static boolean handWritten(Path sources, JavaClass type) {
    JavaClass outer = type;
    while (outer.getEnclosingClass().isPresent()) outer = outer.getEnclosingClass().get();
    if (outer.getSimpleName().startsWith("$") || outer.getSimpleName().isEmpty()) return false;
    return Files.isRegularFile(sources.resolve(outer.getName().replace('.', '/') + ".java"));
  }

  private static boolean jackson(JavaAnnotation<?> annotation) {
    return annotation.getRawType().getName().startsWith(JACKSON);
  }

  private static boolean json(JavaClass type) {
    return type.getAnnotations().stream().anyMatch(JsonNamingRules::jackson)
        || type.getFields().stream()
            .anyMatch(field -> field.getAnnotations().stream().anyMatch(JsonNamingRules::jackson))
        || type.getMethods().stream()
            .anyMatch(method -> method.getAnnotations().stream().anyMatch(JsonNamingRules::jackson))
        || type.getConstructors().stream()
            .anyMatch(
                constructor ->
                    constructor.getAnnotations().stream().anyMatch(JsonNamingRules::jackson)
                        || constructor.getParameters().stream()
                            .anyMatch(
                                parameter ->
                                    parameter.getAnnotations().stream()
                                        .anyMatch(JsonNamingRules::jackson)));
  }

  private static boolean writtenAsOneValue(JavaClass type) {
    return type.getFields().stream().anyMatch(field -> annotated(field.getAnnotations(), VALUE))
        || type.getMethods().stream().anyMatch(method -> annotated(method.getAnnotations(), VALUE));
  }

  private static boolean annotated(
      java.util.Set<? extends JavaAnnotation<?>> annotations, String name) {
    return annotations.stream().anyMatch(one -> one.getRawType().getName().equals(name));
  }

  private static Optional<String> explicit(java.util.Set<? extends JavaAnnotation<?>> annotations) {
    return annotations.stream()
        .filter(one -> one.getRawType().getName().equals(PROPERTY))
        .map(one -> one.get("value").map(String::valueOf).orElse(""))
        .filter(name -> !name.isEmpty())
        .findFirst();
  }

  private static List<String> otherwiseNamed(JavaClass type) {
    boolean snakeCaseStrategy =
        type.getAnnotations().stream()
            .filter(one -> one.getRawType().getName().equals(NAMING))
            .anyMatch(one -> String.valueOf(one.get("value").orElse("")).contains(SNAKE_CASE));
    var members = new TreeSet<String>();
    for (JavaField field : type.getFields()) {
      if (field.getModifiers().contains(JavaModifier.STATIC)
          || field.getModifiers().contains(JavaModifier.TRANSIENT)
          || field.getModifiers().contains(JavaModifier.SYNTHETIC)
          || annotated(field.getAnnotations(), IGNORE)) continue;
      Optional<String> named = explicit(field.getAnnotations());
      if (named.isPresent()) {
        if (!snakeCase(named.get())) members.add(named.get());
      } else if (!snakeCaseStrategy && !snakeCase(field.getName())) members.add(field.getName());
    }
    type.getMethods()
        .forEach(
            method ->
                explicit(method.getAnnotations())
                    .ifPresent(
                        name -> {
                          if (!snakeCase(name)) members.add(name);
                        }));
    type.getConstructors()
        .forEach(
            constructor ->
                constructor
                    .getParameters()
                    .forEach(
                        parameter ->
                            explicit(parameter.getAnnotations())
                                .ifPresent(
                                    name -> {
                                      if (!snakeCase(name)) members.add(name);
                                    })));
    return List.copyOf(members);
  }

  /** Lower-case words, digits and underscores; a JSON Schema keyword's leading $ is allowed. */
  static boolean snakeCase(String name) {
    return name.matches("\\$?[a-z0-9]+(_[a-z0-9]+)*");
  }

  private static Map<String, String> allowed(Path exceptions) {
    Map<String, String> allowed = new TreeMap<>();
    if (!Files.isRegularFile(exceptions))
      throw new IllegalStateException(exceptions + " is missing: the guard needs its list");
    try {
      for (String line : Files.readAllLines(exceptions, StandardCharsets.UTF_8)) {
        if (line.isBlank() || line.startsWith("#")) continue;
        String[] parts = line.split("\t", 2);
        if (parts.length != 2 || parts[1].isBlank())
          throw new IllegalStateException(
              exceptions + ": an entry is a class name, a tab and its reason: " + line);
        allowed.put(parts[0].strip(), parts[1].strip());
      }
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
    return allowed;
  }
}
