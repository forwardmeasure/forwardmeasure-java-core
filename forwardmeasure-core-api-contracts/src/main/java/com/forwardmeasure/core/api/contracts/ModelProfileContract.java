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
package com.forwardmeasure.core.api.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.forwardmeasure.core.api.ModelProfileEndpoint;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Builds the model profile form of a single-operation model contract from the published original:
 * the same operation, request and reply, served on the model profiles' logical origin ({@link
 * ModelProfileEndpoint#ORIGIN}, under the original server's path) and naming its profile in the
 * required query parameter {@link ModelProfileEndpoint#PROFILE_PARAMETER}. A workflow's model call
 * is an operation of this form, so it names a profile and no provider address; the operation
 * adapter sends it to the profile's URL. Written beside the original as {@code
 * model-profile-<original file>}.
 */
public final class ModelProfileContract {
  private ModelProfileContract() {}

  public static void main(String[] arguments) throws IOException {
    for (String filename : arguments) {
      Path source = Path.of(filename);
      ObjectNode document = (ObjectNode) OpenApiOperationExtract.read(source);
      JsonNode servers = document.get("servers");
      if (servers == null || !servers.isArray() || servers.isEmpty())
        throw new IllegalStateException(source + " declares no server to take the path of");
      String path = URI.create(servers.get(0).required("url").asText()).getRawPath();
      ArrayNode logical = document.putArray("servers");
      logical
          .addObject()
          .put("url", ModelProfileEndpoint.ORIGIN + (path == null || path.equals("/") ? "" : path));
      for (var pathItem : document.required("paths")) {
        ((ObjectNode) pathItem).remove("servers");
        for (var entry : pathItem.properties()) {
          if (entry.getValue() instanceof ObjectNode operation && operation.has("operationId")) {
            operation.remove("servers");
            ArrayNode parameters =
                operation.get("parameters") instanceof ArrayNode declared
                    ? declared
                    : operation.putArray("parameters");
            ObjectNode profile = parameters.addObject();
            profile.put("name", ModelProfileEndpoint.PROFILE_PARAMETER);
            profile.put("in", "query");
            profile.put("required", true);
            profile.put(
                "description",
                "The name of the model profile the call runs on, one granted to the run's tenant."
                    + " The operation adapter sends the request to that profile's URL with its"
                    + " API key; the parameter itself is never sent.");
            profile
                .putObject("schema")
                .put("type", "string")
                .put("pattern", ModelProfileEndpoint.PROFILE_NAME_PATTERN);
            parameters
                .addObject()
                .put("name", ModelProfileEndpoint.PROFILE_DIGEST_PARAMETER)
                .put("in", "query")
                .put("required", false)
                .put(
                    "description",
                    "Require this catalogue profile fingerprint before dispatch. Not sent to the"
                        + " provider.")
                .putObject("schema")
                .put("type", "string")
                .put("pattern", ModelProfileEndpoint.PROFILE_DIGEST_PATTERN);
          }
        }
      }
      Path output = source.resolveSibling("model-profile-" + source.getFileName());
      Files.writeString(output, OpenApiOperationExtract.write(document));
    }
  }
}
