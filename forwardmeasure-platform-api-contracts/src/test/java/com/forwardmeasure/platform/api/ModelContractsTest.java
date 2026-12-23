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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The platform's two model contracts (META-INF/forwardmeasure/model-contracts), which the
 * platform-contracts bundle publishes: each is the bytes its provenance record names, OpenAI's is
 * OpenAI's own document with the operation the workflows call, and the platform-owned Anthropic one
 * accepts the reply Anthropic's API reference documents and the request the workflows send, and
 * refuses ones that break it.
 */
class ModelContractsTest {
  @Test
  void anthropicTextAndBlockArraysRoundTripUsingTheirOriginalWireShapes() throws IOException {
    for (String wire :
        List.of("\"a prompt\"", "[]", "[{\"type\":\"text\",\"text\":\"a block\"}]")) {
      var input = JSON.readTree(wire);
      var content =
          JSON.treeToValue(input, com.forwardmeasure.platform.anthropic.TextOrBlocks.class);
      assertEquals(input, JSON.valueToTree(content));
    }
  }

  private static final String DIRECTORY = "/META-INF/forwardmeasure/model-contracts/";
  private static final String OPENAI = "openai-chat-completions.openapi.yaml";
  private static final String ANTHROPIC = "anthropic-messages.openapi.yaml";
  private static final ObjectMapper JSON = JsonTrees.mapper();

  private static final java.nio.file.Path OFFICIAL =
      java.nio.file.Path.of("src/main/openai/openai-openapi.yaml");
  private static final java.nio.file.Path CORRECTIONS =
      java.nio.file.Path.of("src/main/openai/openai-openapi-corrections.yaml");

  /** OpenAI's document with the recorded corrections applied: what the build publishes from. */
  private static JsonNode corrected() throws IOException {
    return com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.correct(
        (ObjectNode)
            com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.read(OFFICIAL),
        com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.read(CORRECTIONS));
  }

  @Test
  void everySourceIsTheBytesItsProvenanceRecords() throws Exception {
    JsonNode provenance = JSON.readTree(bytes("model-contracts-provenance.json"));
    assertEquals(
        provenance.at("/" + OPENAI + "/source/sha256").asText(),
        sha256(java.nio.file.Files.readAllBytes(OFFICIAL)),
        "OpenAI's whole document, kept as the extraction's source");
    assertEquals(
        provenance.at("/" + ANTHROPIC + "/sha256").asText(), sha256(bytes(ANTHROPIC)), ANTHROPIC);
    assertEquals("OpenAI", provenance.at("/" + OPENAI + "/author").asText());
    assertEquals(
        "createChatCompletion", provenance.at("/" + OPENAI + "/extraction/operation_id").asText());
    assertEquals("ForwardMeasure", provenance.at("/" + ANTHROPIC + "/author").asText());
  }

  @Test
  void thePublishedOpenAiContractIsCreateChatCompletionExtractedNodeForNode() throws Exception {
    // OpenAI's own nodes, but for the recorded corrections.
    JsonNode official = corrected();
    byte[] published = bytes(OPENAI);
    JsonNode trimmed = LinearYamlFactory.mapper().readTree(published);
    // A valid OpenAPI 3 document, with OpenAI's own identity and server.
    assertTrue(trimmed.path("openapi").asText().startsWith("3."), "an OpenAPI 3.x document");
    assertEquals(official.get("info"), trimmed.get("info"));
    assertEquals(official.get("servers"), trimmed.get("servers"));
    assertEquals("https://api.openai.com/v1", trimmed.at("/servers/0/url").asText());
    assertEquals(List.of("/chat/completions"), names(trimmed.path("paths")));
    assertEquals(List.of("post"), names(trimmed.at("/paths/~1chat~1completions")));
    JsonNode operation = trimmed.at("/paths/~1chat~1completions/post");
    assertEquals("createChatCompletion", operation.path("operationId").asText());
    assertEquals(official.at("/paths/~1chat~1completions/post"), operation, "node for node");
    // Every component it holds is the official one, and its whole reference closure is there.
    trimmed
        .path("components")
        .fields()
        .forEachRemaining(
            type ->
                type.getValue()
                    .fields()
                    .forEachRemaining(
                        component ->
                            assertEquals(
                                official
                                    .path("components")
                                    .path(type.getKey())
                                    .get(component.getKey()),
                                component.getValue(),
                                type.getKey() + "/" + component.getKey())));
    for (String reference :
        com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.closure(
            official, official.at("/paths/~1chat~1completions/post"))) {
      assertFalse(trimmed.at(reference.substring(1)).isMissingNode(), reference);
    }
    // Small enough to publish, with room to spare.
    assertTrue(published.length < 512 * 1024, () -> published.length + " bytes");
  }

  /**
   * 8 December 2026: gpt-6.2-astra sends "system_fingerprint": null, which OpenAI's document types
   * a string. The correction lets that reply through and still holds the field to text; it applies
   * only while OpenAI's document says string, and a correction with no evidence is refused.
   */
  @Test
  void aRecordedCorrectionAcceptsWhatOpenAiSendsAndFailsOnceOpenAiChangesTheNode()
      throws Exception {
    JsonNode trimmed = LinearYamlFactory.mapper().readTree(bytes(OPENAI));
    Schema reply = component(trimmed, "CreateChatCompletionResponse");
    ObjectNode answer = JSON.createObjectNode();
    answer.put("id", "chatcmpl-1").put("object", "chat.completion").put("created", 1);
    answer.put("model", "gpt-6.2-astra").putNull("system_fingerprint");
    ObjectNode choice = answer.putArray("choices").addObject();
    choice.put("index", 0).put("finish_reason", "stop").putNull("logprobs");
    choice.putObject("message").put("role", "assistant").put("content", "{}").putNull("refusal");
    assertTrue(reply.validate(answer).isEmpty(), () -> reply.validate(answer).toString());
    assertFalse(reply.validate(answer.deepCopy().put("system_fingerprint", 7)).isEmpty());
    JsonNode corrections =
        com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.read(CORRECTIONS);
    ObjectNode changed =
        (ObjectNode)
            com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.read(OFFICIAL);
    ((ObjectNode)
            changed.at(
                "/components/schemas/CreateChatCompletionResponse/properties/system_fingerprint"))
        .putArray("type")
        .add("string")
        .add("null");
    var refused =
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () ->
                com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.correct(
                    changed, corrections));
    assertTrue(refused.getMessage().contains("revise or remove"), refused.getMessage());
    ObjectNode unevidenced = (ObjectNode) corrections.get(0).deepCopy();
    unevidenced.remove("evidence");
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.correct(
                (ObjectNode)
                    com.forwardmeasure.platform.api.contracts.OpenApiOperationExtract.read(
                        OFFICIAL),
                JSON.createArrayNode().add(unevidenced)));
  }

  @Test
  void openAisOwnExamplesValidateAgainstThePublishedContract() throws Exception {
    JsonNode trimmed = LinearYamlFactory.mapper().readTree(bytes(OPENAI));
    Schema request = component(trimmed, "CreateChatCompletionRequest");
    Schema reply = component(trimmed, "CreateChatCompletionResponse");
    int checked = 0;
    for (JsonNode example : trimmed.at("/paths/~1chat~1completions/post/x-oaiMeta/examples")) {
      String curl = example.at("/request/curl").asText();
      int start = curl.indexOf("-d '");
      if (start < 0 || example.path("title").asText().equals("Streaming")) continue;
      JsonNode body = JSON.readTree(curl.substring(start + 4, curl.lastIndexOf('\'')));
      assertTrue(
          request.validate(body).isEmpty(),
          () -> example.path("title") + ": " + request.validate(body));
      JsonNode answer = JSON.readTree(example.path("response").asText());
      assertTrue(
          reply.validate(answer).isEmpty(),
          () -> example.path("title") + ": " + reply.validate(answer));
      checked++;
    }
    assertTrue(checked >= 3, "OpenAI's request and reply examples, " + checked + " checked");
    ObjectNode broken = (ObjectNode) JSON.readTree("{\"model\": \"gpt\"}");
    assertFalse(request.validate(broken).isEmpty(), "messages are required");
  }

  private static Schema component(JsonNode document, String name) {
    ObjectNode root = JSON.createObjectNode().put("$ref", "#/components/schemas/" + name);
    root.set("components", document.get("components"));
    return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(root);
  }

  private static List<String> names(JsonNode node) {
    List<String> names = new java.util.ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  private static String sha256(byte[] content) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
  }

  @Test
  void theDocumentedReplyValidatesAndAMalformedOneDoesNot() throws Exception {
    Schema message = schema("Message");
    ObjectNode reply =
        (ObjectNode)
            JSON.readTree(read("/model-contracts/anthropic-messages-reference-example-reply.json"));
    assertTrue(message.validate(reply).isEmpty(), () -> message.validate(reply).toString());
    assertFalse(message.validate(reply.deepCopy().without("content")).isEmpty());
    assertFalse(message.validate(reply.deepCopy().put("stop_reason", "done")).isEmpty());
    assertFalse(message.validate(reply.deepCopy().put("type", "error")).isEmpty());
    ObjectNode textless = reply.deepCopy();
    ((ObjectNode) textless.withArray("content").get(0)).put("text", 7);
    assertFalse(message.validate(textless).isEmpty());
  }

  @Test
  void theRequestTheWorkflowsSendValidatesAndOneTheContractDoesNotDescribeDoesNot()
      throws Exception {
    Schema request = schema("CreateMessageRequest");
    ObjectNode structured =
        (ObjectNode)
            JSON.readTree(
                """
                {"model": "claude-opus-5-5", "max_tokens": 128000, "system": "Extract evidence.",
                 "messages": [{"role": "user", "content": "The document's text."}],
                 "output_config": {"format": {"type": "json_schema",
                   "schema": {"type": "object", "required": ["outcome"]}}}}
                """);
    assertTrue(
        request.validate(structured).isEmpty(), () -> request.validate(structured).toString());
    assertFalse(request.validate(structured.deepCopy().without("messages")).isEmpty());
    assertFalse(request.validate(structured.deepCopy().put("max_tokens", 0)).isEmpty());
    for (double temperature : List.of(0.0, 0.2, 1.0))
      assertTrue(request.validate(structured.deepCopy().put("temperature", temperature)).isEmpty());
    for (double temperature : List.of(-0.01, 1.01))
      assertFalse(
          request.validate(structured.deepCopy().put("temperature", temperature)).isEmpty());
    assertFalse(request.validate(structured.deepCopy().put("temperature", "cold")).isEmpty());
    assertFalse(
        request.validate(structured.deepCopy().put("unrecognized_parameter", true)).isEmpty());
    // Every model call is sent streamed; a workflow may ask for the ordinary reply itself.
    for (boolean stream : new boolean[] {true, false}) {
      ObjectNode streamed = structured.deepCopy().put("stream", stream);
      assertTrue(request.validate(streamed).isEmpty(), () -> request.validate(streamed).toString());
    }
    assertFalse(request.validate(structured.deepCopy().put("stream", "yes")).isEmpty());
  }

  private static Schema schema(String component) throws IOException {
    JsonNode document = LinearYamlFactory.mapper().readTree(bytes(ANTHROPIC));
    ObjectNode root = JSON.createObjectNode().put("$ref", "#/components/schemas/" + component);
    root.set("components", document.required("components"));
    return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(root);
  }

  private static byte[] bytes(String file) throws IOException {
    try (var stream = ModelContractsTest.class.getResourceAsStream(DIRECTORY + file)) {
      assertNotNull(stream, file);
      return stream.readAllBytes();
    }
  }

  private static String read(String resource) throws IOException {
    try (var stream = ModelContractsTest.class.getResourceAsStream(resource)) {
      assertNotNull(stream, resource);
      return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }
  }
}
