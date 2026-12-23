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
package com.forwardmeasure.platform.api.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.forwardmeasure.platform.api.LinearYamlFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Every list operation of a product's documents pages the platform's one way (paging-v1.json): a
 * {@code cursor} query parameter with the platform's Cursor schema, a positive {@code limit}, and a
 * {@code next_cursor} with the platform's NextCursor schema on the JSON 200 response. No operation
 * takes an offset, a page number, or an {@code after} key.
 *
 * <p>An operation whose cursor continues a list nested in its response (each nested page carrying
 * its own next cursor, such as a graph vertex's truncated neighbours) says so with {@code
 * x-paging-nested}: a reference to that nested next cursor's schema, which must be paging-v1's
 * Cursor (present only while another page follows).
 *
 * <p>{@code after_sequence} is not paging: it reads a history from a sequence number the caller
 * already holds (a change feed), so it stays where a document uses it.
 *
 * <p>A product's specification module extends this with the class-path names of its documents.
 * References into other files of the same contract resolve relative to the document.
 */
public abstract class CursorPagingContract {

  /** Query parameters that page some other way than by cursor; none may appear. */
  public static final Set<String> REFUSED_PARAMETERS =
      Set.of("offset", "after", "start", "page", "page_size", "page_token", "skip");

  private static final ObjectMapper YAML = LinearYamlFactory.mapper();
  private static final ObjectMapper JSON = com.forwardmeasure.platform.api.JsonTrees.mapper();
  private static final Set<String> METHODS =
      Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

  /** Class-path names of the product's OpenAPI documents, for example /META-INF/openapi/x.yaml. */
  protected abstract List<String> productDocuments();

  @Test
  public final void everyListOperationPagesByCursor() {
    List<String> violations = new ArrayList<>();
    for (String document : productDocuments()) {
      violations.addAll(violations(document, new ClassPathDocuments(getClass())));
    }
    assertEquals(
        List.of(),
        violations,
        "Page every list by cursor, as forwardmeasure-platform-api-contracts'"
            + " META-INF/forwardmeasure/openapi/paging-v1.json says");
  }

  /** Reads a document, and the documents its references point into, by class-path name. */
  public interface Documents {
    JsonNode read(String name);
  }

  /** Every way the named document, and the documents it points into, departs from paging-v1. */
  public static List<String> violations(String document, Documents documents) {
    JsonNode paging = platformPaging(documents);
    JsonNode cursor = withoutDescription(paging.at("/components/schemas/Cursor"));
    JsonNode nextCursor = withoutDescription(paging.at("/components/schemas/NextCursor"));
    JsonNode pageSize = paging.at("/components/schemas/PageSize");
    List<String> found = new ArrayList<>();
    JsonNode root = documents.read(document);
    Iterator<Map.Entry<String, JsonNode>> paths = root.path("paths").fields();
    while (paths.hasNext()) {
      Map.Entry<String, JsonNode> path = paths.next();
      JsonNode pathItem = resolve(document, path.getValue(), documents).node();
      List<Located> shared = parameters(document, pathItem.path("parameters"), documents);
      Iterator<Map.Entry<String, JsonNode>> operations = pathItem.fields();
      while (operations.hasNext()) {
        Map.Entry<String, JsonNode> entry = operations.next();
        if (!METHODS.contains(entry.getKey())) {
          continue;
        }
        String operation =
            document
                + " "
                + entry.getKey().toUpperCase(java.util.Locale.ROOT)
                + " "
                + path.getKey();
        Map<String, Located> byName = new LinkedHashMap<>();
        for (Located parameter : shared) {
          byName.put(parameter.node().path("name").asText(), parameter);
        }
        for (Located parameter :
            parameters(document, entry.getValue().path("parameters"), documents)) {
          byName.put(parameter.node().path("name").asText(), parameter);
        }
        for (String name : byName.keySet()) {
          if (REFUSED_PARAMETERS.contains(name)
              && "query".equals(byName.get(name).node().path("in").asText())) {
            found.add(operation + " pages by '" + name + "'; page by cursor");
          }
        }
        JsonNode mode = entry.getValue().get("x-paging-mode");
        boolean checkpoint =
            mode != null && mode.isTextual() && "checkpoint".equals(mode.textValue());
        JsonNode feedItems = entry.getValue().get("x-paging-items");
        if (mode != null && !checkpoint) found.add(operation + " declares an unknown paging mode");
        if (feedItems != null && !checkpoint)
          found.add(operation + " names feed items without checkpoint paging");
        Located cursorParameter = byName.get("cursor");
        if (cursorParameter == null) {
          if (checkpoint) found.add(operation + " declares a checkpoint feed without a cursor");
          continue;
        }
        JsonNode cursorSchema =
            withoutDescription(
                resolve(
                        cursorParameter.document(),
                        cursorParameter.node().path("schema"),
                        documents)
                    .node());
        if (!cursor.equals(cursorSchema)) {
          found.add(
              operation + " has a cursor " + cursorSchema + "; paging-v1's Cursor is " + cursor);
        }
        Located limit = byName.get("limit");
        if (limit == null) {
          found.add(operation + " takes a cursor but no limit");
        } else {
          JsonNode schema =
              resolve(limit.document(), limit.node().path("schema"), documents).node();
          JsonNode defaultSize = schema.path("default");
          var sizeSchema = withoutDescription(schema);
          if (sizeSchema instanceof ObjectNode object) {
            object.remove("default");
          }
          if (!pageSize.equals(sizeSchema)
              || !defaultSize.isIntegralNumber()
              || !defaultSize.canConvertToInt()
              || defaultSize.intValue() < 1) {
            found.add(
                operation
                    + " has a limit "
                    + schema
                    + "; a limit is a positive int32 with a positive default and no upper bound");
          }
        }
        JsonNode nested = entry.getValue().path("x-paging-nested");
        if (nested.isTextual()) {
          if (checkpoint) found.add(operation + " combines a checkpoint feed and nested paging");
          // The cursor continues a list nested in the response (a graph vertex's neighbours, for
          // example): each nested page carries its own next_cursor, which the extension names.
          Located continuation =
              resolve(document, JSON.createObjectNode().put("$ref", nested.asText()), documents);
          JsonNode nestedSchema = withoutDescription(continuation.node());
          if (!cursor.equals(nestedSchema)) {
            found.add(
                operation
                    + " names a nested next_cursor "
                    + nestedSchema
                    + "; a nested page's next_cursor is paging-v1's Cursor "
                    + cursor);
          }
          continue;
        }
        Located response = jsonResponse(document, entry.getValue(), documents);
        if (checkpoint) {
          String items = feedItems == null ? "" : feedItems.asText("");
          JsonNode records =
              response == null ? null : response.node().path("properties").get(items);
          if (records == null
              || !"array"
                  .equals(
                      resolve(response.document(), records, documents)
                          .node()
                          .path("type")
                          .asText()))
            found.add(operation + " must name its response array with x-paging-items");
        }
        JsonNode next =
            response == null ? null : response.node().path("properties").get("next_cursor");
        if (next == null) {
          found.add(operation + " takes a cursor but its JSON 200 response has no next_cursor");
        } else {
          JsonNode nextSchema =
              withoutDescription(resolve(response.document(), next, documents).node());
          if (!nextCursor.equals(nextSchema)) {
            found.add(
                operation
                    + " has a next_cursor "
                    + nextSchema
                    + "; paging-v1's NextCursor is "
                    + nextCursor);
          }
        }
      }
    }
    return found;
  }

  private static JsonNode platformPaging(Documents documents) {
    return documents.read("/META-INF/forwardmeasure/openapi/paging-v1.json");
  }

  private static Located jsonResponse(String document, JsonNode operation, Documents documents) {
    JsonNode response = operation.path("responses").path("200");
    if (response.isMissingNode()) {
      return null;
    }
    Located resolved = resolve(document, response, documents);
    JsonNode schema = resolved.node().path("content").path("application/json").path("schema");
    if (schema.isMissingNode()) {
      return null;
    }
    return resolve(resolved.document(), schema, documents);
  }

  private static List<Located> parameters(String document, JsonNode list, Documents documents) {
    List<Located> parameters = new ArrayList<>();
    for (JsonNode parameter : list) {
      parameters.add(resolve(document, parameter, documents));
    }
    return parameters;
  }

  /** A node and the document it was read from, which its own references are relative to. */
  public record Located(String document, JsonNode node) {}

  private static Located resolve(String document, JsonNode node, Documents documents) {
    String current = document;
    JsonNode value = node;
    for (int depth = 0; value.has("$ref") && depth < 32; depth++) {
      String reference = value.path("$ref").asText();
      int hash = reference.indexOf('#');
      String file = hash < 0 ? reference : reference.substring(0, hash);
      String pointer = hash < 0 ? "" : reference.substring(hash + 1);
      if (!file.isEmpty()) {
        current = URI.create("file:" + current).resolve(file).getPath();
      }
      value = documents.read(current).at(pointer);
      if (value.isMissingNode()) {
        throw new IllegalArgumentException(reference + " in " + document + " points at nothing");
      }
    }
    return new Located(current, value);
  }

  private static JsonNode withoutDescription(JsonNode schema) {
    JsonNode copy = schema.deepCopy();
    if (copy instanceof ObjectNode object) {
      object.remove("description");
      object.remove("title");
      object.remove("example");
      object.remove("examples");
    }
    return copy;
  }

  /** Documents read from the class path, YAML or JSON by name. */
  public static final class ClassPathDocuments implements Documents {
    private final Class<?> anchor;
    private final Map<String, JsonNode> read = new LinkedHashMap<>();

    public ClassPathDocuments(Class<?> anchor) {
      this.anchor = anchor;
    }

    @Override
    public JsonNode read(String name) {
      return read.computeIfAbsent(name, this::load);
    }

    private JsonNode load(String name) {
      try (InputStream stream = anchor.getResourceAsStream(name)) {
        assertNotNull(stream, name + " is not on the class path");
        JsonNode document = (name.endsWith(".json") ? JSON : YAML).readTree(stream);
        assertFalse(document == null || document.isMissingNode(), name + " is empty");
        return document;
      } catch (IOException exception) {
        throw new UncheckedIOException("Could not read " + name, exception);
      }
    }
  }
}
