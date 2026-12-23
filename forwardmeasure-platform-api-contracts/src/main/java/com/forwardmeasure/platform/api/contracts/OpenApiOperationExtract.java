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
package com.forwardmeasure.platform.api.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.forwardmeasure.platform.api.LinearYamlFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;

/**
 * Extracts one operation from a third party's OpenAPI document, mechanically and without editing
 * anything: the document's {@code openapi}, {@code info}, {@code servers} and {@code security}, the
 * operation (method) of the one path, that path's own parameters, and every component the operation
 * references, transitively, each node copied unchanged from the source. Run at build
 * (exec-maven-plugin) to produce the platform's published model contract from the provider's own
 * document, which is kept whole in the repository as the source.
 *
 * <p>The one exception is a recorded correction ({@link #correct}): where the provider's API sends
 * what its own document says it never sends, a corrections file names the node, the value the
 * document holds there, the value that replaces it, and the evidence. A correction applies only
 * while the document still holds that value, so a provider's change to the node fails the build
 * rather than being silently overwritten.
 */
public final class OpenApiOperationExtract {
  private OpenApiOperationExtract() {}

  /**
   * Arguments: the source document, the output file, the path, the method and, optionally, the
   * corrections file.
   */
  public static void main(String[] arguments) throws IOException {
    if (arguments.length != 4 && arguments.length != 5) {
      throw new IllegalArgumentException(
          "usage: OpenApiOperationExtract <source> <output> <path> <method> [<corrections>]");
    }
    Path output = Path.of(arguments[1]);
    Files.createDirectories(output.getParent());
    ObjectNode extracted = extract(read(Path.of(arguments[0])), arguments[2], arguments[3]);
    if (arguments.length == 5) correct(extracted, read(Path.of(arguments[4])));
    Files.writeString(output, write(extracted));
  }

  /**
   * Applies each correction to {@code extracted}: at its {@code pointer} (an RFC 6901 JSON pointer
   * into the extracted document), the node must be exactly {@code replaces}, and becomes {@code
   * with}. Every correction states its {@code evidence}. Refuses a correction whose node is missing
   * or no longer {@code replaces}: the provider changed it, and the correction must be revisited.
   */
  public static ObjectNode correct(ObjectNode extracted, JsonNode corrections) {
    Objects.requireNonNull(extracted, "extracted");
    if (corrections == null || !corrections.isArray()) {
      throw new IllegalArgumentException("the corrections file is not a list of corrections");
    }
    for (JsonNode correction : corrections) {
      String pointer = correction.path("pointer").asText("");
      JsonNode replaces = correction.get("replaces");
      JsonNode with = correction.get("with");
      if (!pointer.startsWith("/")
          || replaces == null
          || with == null
          || correction.path("evidence").asText("").isBlank()) {
        throw new IllegalArgumentException(
            "a correction needs a pointer, replaces, with and its evidence: " + correction);
      }
      int last = pointer.lastIndexOf('/');
      JsonNode parent = extracted.at(pointer.substring(0, last));
      String field = pointer.substring(last + 1).replace("~1", "/").replace("~0", "~");
      if (!(parent instanceof ObjectNode holder) || !replaces.equals(holder.get(field))) {
        throw new IllegalArgumentException(
            "the provider's document no longer holds "
                + replaces
                + " at "
                + pointer
                + " (it holds "
                + (parent instanceof ObjectNode holder ? holder.get(field) : null)
                + "): revise or remove the correction");
      }
      holder.set(field, with.deepCopy());
    }
    return extracted;
  }

  /** The document holding only {@code method} of {@code path} and its reference closure. */
  public static ObjectNode extract(JsonNode source, String path, String method) {
    Objects.requireNonNull(source, "source");
    JsonNode pathItem = source.path("paths").path(path);
    JsonNode operation = pathItem.path(method);
    if (!operation.isObject()) {
      throw new IllegalArgumentException(
          "the document has no " + method.toUpperCase(java.util.Locale.ROOT) + " " + path);
    }
    ObjectNode result = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    for (String field : new String[] {"openapi", "info", "servers", "security"}) {
      if (source.has(field)) result.set(field, source.get(field).deepCopy());
    }
    ObjectNode item = result.putObject("paths").putObject(path);
    if (pathItem.has("parameters")) item.set("parameters", pathItem.get("parameters").deepCopy());
    item.set(method, operation.deepCopy());
    ObjectNode components = result.putObject("components");
    for (String reference : closure(source, item, result.path("security"))) {
      String[] segments = reference.substring(2).split("/");
      if (segments.length != 3 || !segments[0].equals("components")) {
        throw new IllegalArgumentException("not a component reference: " + reference);
      }
      String type = segments[1];
      String name = segments[2].replace("~1", "/").replace("~0", "~");
      JsonNode component = source.path("components").path(type).path(name);
      if (component.isMissingNode()) {
        throw new IllegalArgumentException("unresolved reference " + reference);
      }
      ((ObjectNode) components.withObject("/" + type)).set(name, component.deepCopy());
    }
    // The security requirements name security schemes, which a reference doesn't reach.
    for (JsonNode requirement : result.path("security")) {
      requirement
          .fieldNames()
          .forEachRemaining(
              scheme ->
                  ((ObjectNode) components.withObject("/securitySchemes"))
                      .set(
                          scheme,
                          source
                              .path("components")
                              .path("securitySchemes")
                              .path(scheme)
                              .deepCopy()));
    }
    return result;
  }

  /** Every local reference reachable from {@code roots}, in the order first reached. */
  public static Set<String> closure(JsonNode source, JsonNode... roots) {
    Set<String> reached = new LinkedHashSet<>();
    Deque<JsonNode> pending = new ArrayDeque<>(java.util.Arrays.asList(roots));
    while (!pending.isEmpty()) {
      JsonNode node = pending.pop();
      if (node.isObject()) {
        JsonNode reference = node.get("$ref");
        if (reference != null && reference.isTextual()) {
          String target = reference.asText();
          if (!target.startsWith("#/")) {
            throw new IllegalArgumentException("not a local reference: " + target);
          }
          if (reached.add(target)) pending.push(source.at(target.substring(1)));
        }
        node.elements().forEachRemaining(pending::push);
      } else if (node.isArray()) {
        node.elements().forEachRemaining(pending::push);
      }
    }
    return reached;
  }

  /** The YAML document at {@code file}, read whole whatever its size. */
  public static JsonNode read(Path file) throws IOException {
    LoaderOptions options = new LoaderOptions();
    options.setCodePointLimit(Integer.MAX_VALUE);
    return new ObjectMapper(
            new LinearYamlFactory(LinearYamlFactory.builder().loaderOptions(options)))
        .readTree(file.toFile());
  }

  static String write(JsonNode document) throws IOException {
    return new ObjectMapper(
            new LinearYamlFactory(
                LinearYamlFactory.builder()
                    .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                    .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)))
        .writeValueAsString(document);
  }
}
