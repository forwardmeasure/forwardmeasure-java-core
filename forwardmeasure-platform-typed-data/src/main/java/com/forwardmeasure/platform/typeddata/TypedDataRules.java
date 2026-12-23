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

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaGenericArrayType;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.JavaTypeVariable;
import com.tngtech.archunit.core.domain.JavaWildcardType;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Our data is typed: no field of hand-written code holds a JSON tree (Jackson's or Jakarta JSON's),
 * a map or collection of objects, or Object, unless {@link PassThrough} says at the declaration why
 * the data is not ours to type. Generated models are held to the same rule: a schema member that is
 * not ours to type carries {@code x-field-extra-annotation:
 * '@com.forwardmeasure.platform.typeddata.PassThrough("...")'} in its specification, which the
 * generator puts on the field. Static fields (constants, shared mappers) and a framework's own
 * compile-time classes (Micronaut's {@code $Name$Definition...}) are outside the rule.
 */
public final class TypedDataRules {

  private static final Set<String> UNTYPED =
      Set.of(
          "java.lang.Object",
          "com.fasterxml.jackson.databind.JsonNode",
          "jakarta.json.JsonValue",
          "jakarta.json.JsonStructure",
          "jakarta.json.JsonObject",
          "jakarta.json.JsonArray");

  private static final String JACKSON_NODES = "com.fasterxml.jackson.databind.node.";

  /** Containers whose elements are the data they hold: an untyped element is untyped data. */
  private static final Set<String> CONTAINERS =
      Set.of(
          "java.util.Map",
          "java.util.HashMap",
          "java.util.LinkedHashMap",
          "java.util.TreeMap",
          "java.util.SortedMap",
          "java.util.NavigableMap",
          "java.util.concurrent.ConcurrentHashMap",
          "java.util.concurrent.ConcurrentMap",
          "java.util.List",
          "java.util.ArrayList",
          "java.util.LinkedList",
          "java.util.Set",
          "java.util.HashSet",
          "java.util.LinkedHashSet",
          "java.util.SortedSet",
          "java.util.Collection",
          "java.lang.Iterable",
          "java.util.Optional",
          "java.util.concurrent.atomic.AtomicReference");

  private TypedDataRules() {}

  /**
   * The rule over {@code classes}: every instance field, hand-written or generated from our
   * specifications, holds typed data or says why not.
   */
  public static ArchRule ourDataIsTyped() {
    DescribedPredicate<JavaField> ours =
        DescribedPredicate.describe(
            "instance fields of our classes",
            field ->
                !field.getModifiers().contains(JavaModifier.STATIC)
                    && !field.getModifiers().contains(JavaModifier.SYNTHETIC)
                    && !field.isAnnotatedWith(PassThrough.class)
                    && !isFrameworkGenerated(field.getOwner()));
    return ArchRuleDefinition.fields()
        .that(ours)
        .should(holdTypedData())
        .allowEmptyShould(true)
        .because(
            "our data has a generated model; data that is not ours to type says why with"
                + " @PassThrough at its declaration (in a specification, with"
                + " x-field-extra-annotation)");
  }

  /**
   * Checks the production classes of every module under {@code repository}: each directory with
   * {@code src/main/java} or {@code target/generated-sources} (a models module holds only what its
   * generator wrote), read from its {@code target/classes}. A module with sources and no compiled
   * classes fails the check, so a module is never skipped unseen.
   */
  public static void assertOurDataIsTyped(Path repository) {
    List<Path> modules = modules(repository);
    List<Path> classes = new ArrayList<>();
    for (Path module : modules) {
      Path compiled = module.resolve("target/classes");
      if (!Files.isDirectory(compiled) || !containsFile(compiled, ".class"))
        throw new IllegalStateException(
            module
                + " has production Java sources but no compiled class files in target/classes:"
                + " compile it before this check");
      classes.add(compiled);
    }
    JavaClasses imported = new ClassFileImporter().importPaths(classes);
    ourDataIsTyped().check(imported);
  }

  /**
   * The directories under {@code repository} that hold production Java sources, written or
   * generated.
   */
  static List<Path> modules(Path repository) {
    try (Stream<Path> paths = Files.walk(repository)) {
      return paths
          .filter(
              path ->
                  (path.endsWith(Path.of("src", "main", "java"))
                          || path.endsWith(Path.of("target", "generated-sources")))
                      && containsFile(path, ".java"))
          .map(path -> path.getParent().getParent())
          .map(path -> path.endsWith("src") ? path.getParent() : path)
          .filter(module -> !module.toString().contains("/target/"))
          .filter(module -> !module.toString().contains("/node_modules/"))
          .distinct()
          .sorted()
          .toList();
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  private static boolean containsFile(Path directory, String suffix) {
    try (Stream<Path> files = Files.walk(directory)) {
      return files.anyMatch(file -> file.toString().endsWith(suffix) && Files.isRegularFile(file));
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  /** Micronaut's compile-time bean definitions and introspections ({@code $Name$Definition...}). */
  private static boolean isFrameworkGenerated(JavaClass owner) {
    // Micronaut writes them as top-level classes whose names carry the $ (no enclosing class).
    String name = owner.getName();
    if (name.substring(name.lastIndexOf('.') + 1).startsWith("$")) return true;
    for (JavaClass type = owner; type != null; type = type.getEnclosingClass().orElse(null))
      if (type.getSimpleName().startsWith("$")) return true;
    return false;
  }

  /**
   * Protoc caches a singular string as either UTF-8 bytes or a decoded String. Both generated
   * getters read the same private field. In particular, a oneof's shared Object storage does not
   * correspond to a getter with the oneof's name and remains subject to the rule.
   */
  private static boolean isProtobufStringStorage(JavaField field) {
    String name = field.getName();
    if (!field.getModifiers().contains(JavaModifier.PRIVATE)
        || !field.getRawType().isEquivalentTo(Object.class)
        || !name.endsWith("_")
        || name.length() < 2) return false;

    JavaClass owner = field.getOwner();
    String base = owner.getRawSuperclass().map(JavaClass::getName).orElse("");
    if (!base.equals("com.google.protobuf.GeneratedMessage")
        && !base.equals("com.google.protobuf.GeneratedMessage$Builder")) return false;

    String getter =
        "get" + Character.toUpperCase(name.charAt(0)) + name.substring(1, name.length() - 1);
    return readsWithPublicGetter(field, getter, "java.lang.String")
        && readsWithPublicGetter(field, getter + "Bytes", "com.google.protobuf.ByteString");
  }

  private static boolean readsWithPublicGetter(JavaField field, String getter, String returnType) {
    return field.getAccessesToSelf().stream()
        .filter(access -> access.getAccessType() == JavaFieldAccess.AccessType.GET)
        .map(JavaFieldAccess::getOrigin)
        .anyMatch(
            method ->
                method.getOwner().equals(field.getOwner())
                    && method.getName().equals(getter)
                    && method.getRawParameterTypes().isEmpty()
                    && method.getRawReturnType().getName().equals(returnType)
                    && method.getModifiers().contains(JavaModifier.PUBLIC)
                    && !method.getModifiers().contains(JavaModifier.STATIC));
  }

  private static ArchCondition<JavaField> holdTypedData() {
    return new ArchCondition<>("hold typed data") {
      @Override
      public void check(JavaField field, ConditionEvents events) {
        String untyped = untyped(field.getType(), false);
        if (untyped != null && !isProtobufStringStorage(field))
          events.add(
              SimpleConditionEvent.violated(
                  field,
                  field.getFullName() + " holds " + untyped + " " + field.getSourceCodeLocation()));
      }
    };
  }

  /**
   * What makes {@code type} untyped data, or null when it is typed. {@code element} is true inside
   * a container, where an unbounded wildcard is any value.
   */
  static String untyped(JavaType type, boolean element) {
    if (type instanceof JavaGenericArrayType array) return untyped(array.getComponentType(), true);
    if (type instanceof JavaTypeVariable<?>) return null;
    if (type instanceof JavaWildcardType wildcard)
      return element && wildcard.getUpperBounds().stream().allMatch(TypedDataRules::isObject)
          ? "a wildcard (any value)"
          : null;
    if (type instanceof JavaParameterizedType parameterized) {
      String raw = parameterized.toErasure().getName();
      String own = untypedClass(raw);
      if (own != null) return own;
      if (!CONTAINERS.contains(raw)) return null;
      for (JavaType argument : parameterized.getActualTypeArguments()) {
        String inner = untyped(argument, true);
        if (inner != null) return parameterized.toErasure().getSimpleName() + " of " + inner;
      }
      return null;
    }
    JavaClass erased = type.toErasure();
    if (erased.isArray()) return untyped(erased.getComponentType(), true);
    return untypedClass(erased.getName());
  }

  private static boolean isObject(JavaType bound) {
    return bound.toErasure().getName().equals("java.lang.Object");
  }

  private static String untypedClass(String name) {
    if (name.equals("java.lang.Object")) return "Object";
    if (UNTYPED.contains(name) || name.startsWith(JACKSON_NODES))
      return "a JSON tree (" + name.substring(name.lastIndexOf('.') + 1) + ")";
    return null;
  }
}
