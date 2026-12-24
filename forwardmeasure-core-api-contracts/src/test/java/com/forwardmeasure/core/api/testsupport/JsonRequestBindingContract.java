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
package com.forwardmeasure.core.api.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.forwardmeasure.core.api.JsonTrees;
import com.forwardmeasure.core.api.model.JsonDocumentValue;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Shared HTTP contract for framework resources that echo the bound Problem detail as plain text.
 */
public abstract class JsonRequestBindingContract {
  private final ObjectMapper mapper = JsonTrees.mapper();

  protected abstract URI endpoint();

  @Test
  public void aSmallFieldReachesTheResource() throws Exception {
    var response = post(mapper.writeValueAsBytes(problem("ordinary")));
    assertEquals(200, response.statusCode(), response.body());
    assertEquals("ordinary", response.body());
  }

  @Test
  public void aTwentyOneMillionCharacterFieldReachesTheResourceInFull() throws Exception {
    String detail = "0123456789".repeat(2_100_000);
    var response = post(mapper.writeValueAsBytes(problem(detail)));
    assertEquals(200, response.statusCode());
    assertEquals(detail.length(), response.body().length());
    assertTrue(detail.equals(response.body()), "The resource must receive every character");
  }

  @Test
  public void aLongMapKeyReachesTheResourceInFull() throws Exception {
    String key = "property".repeat(10_000);
    var document =
        new JsonDocumentValue()
            .valueType(JsonDocumentValue.ValueTypeEnum.JSON)
            .valueJson(
                com.forwardmeasure.core.api.ContractJson.values(
                    Map.of(key, com.fasterxml.jackson.databind.node.TextNode.valueOf("value"))));
    var response = post(URI.create(endpoint() + "/document"), mapper.writeValueAsBytes(document));
    assertEquals(200, response.statusCode());
    assertTrue(key.equals(response.body()), "The resource must receive the complete map key");
  }

  @Test
  public void anIntegerTooLongForTheStatusFieldHasATypedViolation() throws Exception {
    ObjectNode request = mapper.valueToTree(problem("invalid status"));
    request.put("status", BigInteger.TEN.pow(1_000));
    var response = post(mapper.writeValueAsBytes(request));
    assertEquals(400, response.statusCode(), response.body());
    var problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.BAD_REQUEST.getValue(), problem.getType());
    assertEquals(
        PlatformViolationCode.INVALID_VALUE.getValue(),
        problem.getViolations().getFirst().getCode());
  }

  @Test
  public void aTruncatedRequestStillReturnsTheTypedBadRequest() throws Exception {
    byte[] valid = mapper.writeValueAsBytes(problem("incomplete"));
    var response = post(Arrays.copyOf(valid, valid.length - 1));
    assertEquals(400, response.statusCode(), response.body());
    var problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.BAD_REQUEST.getValue(), problem.getType());
    assertEquals(400, problem.getStatus());
  }

  @Test
  public void aNullForARequiredFieldIsRefusedAsATypedBadRequestNamingTheField() throws Exception {
    ObjectNode request = mapper.valueToTree(problem("null title"));
    request.putNull("title");
    var response = post(mapper.writeValueAsBytes(request));
    assertEquals(400, response.statusCode(), response.body());
    var problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.BAD_REQUEST.getValue(), problem.getType());
    assertEquals(400, problem.getStatus());
    assertTrue(
        problem.getViolations().stream().anyMatch(v -> "title".equals(v.getField())),
        response.body());
  }

  @Test
  public void aMissingRequiredFieldIsRefusedAsATypedBadRequestNamingTheField() throws Exception {
    ObjectNode request = mapper.valueToTree(problem("missing title"));
    request.remove("title");
    var response = post(mapper.writeValueAsBytes(request));
    assertEquals(400, response.statusCode(), response.body());
    var problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.BAD_REQUEST.getValue(), problem.getType());
    assertEquals(400, problem.getStatus());
    assertTrue(
        problem.getViolations().stream()
            .anyMatch(
                v ->
                    "title".equals(v.getField())
                        && PlatformViolationCode.REQUIRED.getValue().equals(v.getCode())),
        response.body());
  }

  @Test
  public void aNullForARequiredMapFieldIsRefusedAsATypedBadRequestNamingTheField()
      throws Exception {
    var response =
        post(
            URI.create(endpoint() + "/document"),
            "{\"value_type\":\"json\",\"value_json\":null}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    assertEquals(400, response.statusCode(), response.body());
    var problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.BAD_REQUEST.getValue(), problem.getType());
    assertEquals(400, problem.getStatus());
    assertTrue(
        problem.getViolations().stream().anyMatch(v -> "value_json".equals(v.getField())),
        response.body());
  }

  protected static Problem problem(String detail) {
    return new Problem()
        .type(PlatformProblemType.BAD_REQUEST.getValue())
        .title("Bad Request")
        .status(400)
        .detail(detail);
  }

  private HttpResponse<String> post(byte[] body) throws Exception {
    return post(endpoint(), body);
  }

  protected HttpResponse<String> post(URI uri, byte[] body) throws Exception {
    try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
      var request =
          HttpRequest.newBuilder(uri)
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofByteArray(body))
              .build();
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }
}
