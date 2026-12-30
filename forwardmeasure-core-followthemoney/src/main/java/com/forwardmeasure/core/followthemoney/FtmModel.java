/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.core.followthemoney;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * FollowTheMoney's schema model, as pinned in this module: every schema, what it extends, its
 * properties (own and inherited), each property's type and range, and each interval schema's edge.
 *
 * <p>The schema files are FtM's own, copied verbatim from {@code opensanctions/followthemoney} at
 * the pinned tag, with FtM's MIT licence beside them. {@code SHA256SUMS} names every file and its
 * digest; loading refuses the model if a file is missing or differs, so a mapping is never checked
 * against an altered copy.
 */
public final class FtmModel {

  /** The pinned FtM release. */
  public static final String VERSION = "4.13.0";

  private static final String ROOT = "/META-INF/forwardmeasure/followthemoney/";
  private static volatile FtmModel pinned;

  private final String version;
  private final Map<String, FtmSchema> schemata;
  private final Map<String, Set<String>> typeValues;

  private FtmModel(
      String version, Map<String, FtmSchema> schemata, Map<String, Set<String>> typeValues) {
    this.version = version;
    this.schemata = Collections.unmodifiableMap(schemata);
    this.typeValues = Collections.unmodifiableMap(typeValues);
  }

  /** The pinned model, loaded once. */
  public static FtmModel pinned() {
    FtmModel model = pinned;
    if (model == null) {
      synchronized (FtmModel.class) {
        model = pinned;
        if (model == null) {
          model = load(VERSION);
          pinned = model;
        }
      }
    }
    return model;
  }

  /**
   * Loads one pinned release from the classpath.
   *
   * @throws IllegalStateException if the release is absent, a file is missing, or a digest differs
   */
  public static FtmModel load(String version) {
    String base = ROOT + version + "/";
    byte[] sums = read(base + "SHA256SUMS");
    ObjectMapper yaml = new ObjectMapper(new YAMLFactory());
    Map<String, FtmSchema> schemata = new LinkedHashMap<>();
    for (String line : new String(sums, StandardCharsets.UTF_8).split("\n")) {
      if (line.isBlank()) continue;
      String[] parts = line.trim().split("\\s+", 2);
      if (parts.length != 2) {
        throw new IllegalStateException(
            "FtM " + version + " SHA256SUMS has a malformed line: " + line);
      }
      String file = parts[1].startsWith("*") ? parts[1].substring(1) : parts[1];
      byte[] bytes = read(base + "schema/" + file);
      String actual = sha256(bytes);
      if (!actual.equals(parts[0])) {
        throw new IllegalStateException(
            "FtM "
                + version
                + " schema file "
                + file
                + " has SHA-256 "
                + actual
                + ", but SHA256SUMS says "
                + parts[0]);
      }
      JsonNode doc;
      try {
        doc = yaml.readTree(bytes);
      } catch (IOException ex) {
        throw new IllegalStateException(
            "FtM " + version + " schema file " + file + " is unreadable", ex);
      }
      doc.properties()
          .forEach(e -> schemata.put(e.getKey(), parseSchema(e.getKey(), e.getValue())));
    }
    if (schemata.isEmpty()) {
      throw new IllegalStateException("FtM " + version + " has no schemata");
    }
    for (FtmSchema schema : schemata.values()) {
      for (String parent : schema.extendsNames()) {
        if (!schemata.containsKey(parent)) {
          throw new IllegalStateException(
              "FtM schema " + schema.name() + " extends " + parent + ", which does not exist");
        }
      }
    }
    Map<String, Set<String>> typeValues = new LinkedHashMap<>();
    typeValues.put("topic", values(base, "topics.txt"));
    typeValues.put("gender", values(base, "genders.txt"));
    return new FtmModel(version, schemata, typeValues);
  }

  /**
   * The values an FtM property type allows, for the types FtM closes (topic, gender); empty when
   * the type takes any value.
   */
  public Optional<Set<String>> allowedValues(String type) {
    return Optional.ofNullable(typeValues.get(type));
  }

  private static Set<String> values(String base, String file) {
    byte[] bytes = read(base + "types/" + file);
    String expected = null;
    for (String line :
        new String(read(base + "TYPES.SHA256SUMS"), StandardCharsets.UTF_8).split("\n")) {
      String[] parts = line.trim().split("\\s+", 2);
      if (parts.length == 2 && parts[1].equals(file)) expected = parts[0];
    }
    if (expected == null || !expected.equals(sha256(bytes))) {
      throw new IllegalStateException(
          "FtM type file " + file + " is missing from TYPES.SHA256SUMS or differs from it");
    }
    Set<String> out = new LinkedHashSet<>();
    for (String line : new String(bytes, StandardCharsets.UTF_8).split("\n")) {
      String v = line.trim();
      if (!v.isEmpty() && !v.startsWith("#")) out.add(v);
    }
    return Collections.unmodifiableSet(out);
  }

  /** The release this model is. */
  public String version() {
    return version;
  }

  /** Every schema name, in file order. */
  public Set<String> schemaNames() {
    return schemata.keySet();
  }

  /** The named schema, if it exists. */
  public Optional<FtmSchema> schema(String name) {
    return Optional.ofNullable(schemata.get(name));
  }

  /** True when {@code schema} is {@code ancestor} or extends it, directly or indirectly. */
  public boolean isA(String schema, String ancestor) {
    return ancestors(schema).contains(ancestor);
  }

  /** The schema itself and every schema it extends, nearest first. Empty if it does not exist. */
  public Set<String> ancestors(String schema) {
    Set<String> seen = new LinkedHashSet<>();
    if (!schemata.containsKey(schema)) return seen;
    Deque<String> queue = new ArrayDeque<>(List.of(schema));
    while (!queue.isEmpty()) {
      String name = queue.removeFirst();
      if (seen.add(name)) queue.addAll(schemata.get(name).extendsNames());
    }
    return seen;
  }

  /** A property of the schema, its own or one it inherits. */
  public Optional<FtmProperty> property(String schema, String property) {
    for (String name : ancestors(schema)) {
      FtmProperty p = schemata.get(name).ownProperties().get(property);
      if (p != null) return Optional.of(p);
    }
    return Optional.empty();
  }

  /** Every property of the schema, its own and inherited; the nearest definition wins. */
  public Map<String, FtmProperty> properties(String schema) {
    Map<String, FtmProperty> all = new LinkedHashMap<>();
    for (String name : ancestors(schema)) {
      schemata.get(name).ownProperties().forEach(all::putIfAbsent);
    }
    return all;
  }

  /**
   * True when an entity of schema {@code value} may be the value of {@code property} on {@code
   * schema}: the property is an entity reference and {@code value} is its range or extends it.
   */
  public boolean accepts(String schema, String property, String value) {
    return property(schema, property)
        .filter(p -> "entity".equals(p.type()) && p.range() != null)
        .map(p -> isA(value, p.range()))
        .orElse(false);
  }

  private static FtmSchema parseSchema(String name, JsonNode node) {
    List<String> parents = new ArrayList<>();
    node.path("extends").forEach(e -> parents.add(e.asText()));
    Map<String, FtmProperty> props = new LinkedHashMap<>();
    node.path("properties")
        .properties()
        .forEach(
            e -> {
              JsonNode p = e.getValue();
              props.put(
                  e.getKey(),
                  new FtmProperty(
                      e.getKey(),
                      name,
                      p.path("type").asText("string"),
                      p.hasNonNull("range") ? p.get("range").asText() : null,
                      p.path("deprecated").asBoolean(false)));
            });
    JsonNode edge = node.get("edge");
    FtmSchema.Edge e =
        edge == null || edge.isNull()
            ? null
            : new FtmSchema.Edge(edge.path("source").asText(), edge.path("target").asText());
    return new FtmSchema(
        name,
        node.path("label").asText(name),
        node.path("abstract").asBoolean(false),
        List.copyOf(parents),
        e,
        Collections.unmodifiableMap(props));
  }

  private static byte[] read(String resource) {
    try (InputStream in = FtmModel.class.getResourceAsStream(resource)) {
      if (in == null) throw new IllegalStateException("Missing FtM resource " + resource);
      return in.readAllBytes();
    } catch (IOException ex) {
      throw new IllegalStateException("Cannot read FtM resource " + resource, ex);
    }
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
