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
package com.forwardmeasure.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The shared Java client templates stay upstream's, at the openapi-generator version the platform
 * pins, but for their stated change: a new openapi-generator release fails here until the override
 * is taken from it again.
 */
class JavaTemplateSyncTest {
  private static final String OURS = "META-INF/openapi-generator/java/libraries/apache-httpclient/";
  private static final String UPSTREAM = "Java/libraries/apache-httpclient/";

  private static final String READ_ALWAYS =
      "      String message = EntityUtils.toString(response.getEntity());\n";
  private static final String READ_WHEN_PRESENT =
      "      HttpEntity entity = response.getEntity();\n"
          + "      String message = entity == null ? null : EntityUtils.toString(entity);\n";

  private static final String DROP_EVERY_NULL =
      "    objectMapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);\n";
  private static final String KEEP_DATA_NULLS =
      "    // A model's null field is left out; a null inside free-form JSON (a map, an object"
          + " typed\n"
          + "    // Object) is data and is sent as it is. setSerializationInclusion(NON_NULL) also"
          + " dropped those,\n"
          + "    // so a payload's digest no longer matched what arrived (2026-11-17: Selfsame's"
          + " resolution\n"
          + "    // settings lost 42 \"qualify_by\": null on the way to AgentOS, and every apply"
          + " was refused).\n"
          + "    objectMapper.setDefaultPropertyInclusion(\n"
          + "        JsonInclude.Value.construct(JsonInclude.Include.NON_NULL,"
          + " JsonInclude.Include.ALWAYS));\n";

  /** Upstream's read timeout: a field, its accessors, and the request configuration it sets. */
  private static final String READ_TIMEOUT_FIELD = "  protected int readTimeout = 0;\n";

  private static final String READ_TIMEOUT_ACCESSORS =
      "  /**\n"
          + "   * Read timeout (in milliseconds).\n"
          + "   * @return Read timeout\n"
          + "   */\n"
          + "  public int getReadTimeout() {\n"
          + "    return readTimeout;\n"
          + "  }\n"
          + "\n"
          + "  /**\n"
          + "   * Set the read timeout (in milliseconds), i.e. the response timeout\n"
          + "   * while waiting for data after the connection is established.\n"
          + "   * A value of 0 means the HTTP client's default response timeout is used,\n"
          + "   * otherwise values must be between 1 and {@link Integer#MAX_VALUE}.\n"
          + "   * The timeout is applied to each request via its request configuration;\n"
          + "   * other request configuration defaults of the underlying HTTP client\n"
          + "   * are preserved.\n"
          + "   * @param readTimeout Read timeout in milliseconds\n"
          + "   * @return API client\n"
          + "   * @throws IllegalArgumentException if readTimeout is negative\n"
          + "   */\n"
          + "  public ApiClient setReadTimeout(int readTimeout) {\n"
          + "    if (readTimeout < 0) {\n"
          + "      throw new IllegalArgumentException(\"readTimeout must not be negative\");\n"
          + "    }\n"
          + "    this.readTimeout = readTimeout;\n"
          + "    return this;\n"
          + "  }\n"
          + "\n";

  private static final String CONNECTED_CALLS_TIMED =
      "    if (connectionTimeout > 0 || readTimeout > 0) {\n"
          + "      // start from the default request configuration of the underlying HTTP client,"
          + " if\n"
          + "      // accessible, so that only the configured timeouts are overridden\n"
          + "      RequestConfig defaultConfig = httpClient instanceof Configurable ?"
          + " ((Configurable) httpClient).getConfig() : null;\n"
          + "      RequestConfig.Builder requestConfigBuilder = defaultConfig == null ?"
          + " RequestConfig.custom() : RequestConfig.copy(defaultConfig);\n"
          + "      if (connectionTimeout > 0) {\n"
          + "       "
          + " requestConfigBuilder.setConnectTimeout(Timeout.ofMilliseconds(connectionTimeout));\n"
          + "      }\n"
          + "      if (readTimeout > 0) {\n"
          + "       "
          + " requestConfigBuilder.setResponseTimeout(Timeout.ofMilliseconds(readTimeout));\n"
          + "      }\n"
          + "      context.setRequestConfig(requestConfigBuilder.build());\n"
          + "    }\n";

  private static final String CONNECTED_CALLS_WAIT =
      "    // start from the default request configuration of the underlying HTTP client, if\n"
          + "    // accessible, so that only the timeouts below are overridden\n"
          + "    RequestConfig defaultConfig = httpClient instanceof Configurable ? ((Configurable)"
          + " httpClient).getConfig() : null;\n"
          + "    RequestConfig.Builder requestConfigBuilder = defaultConfig == null ?"
          + " RequestConfig.custom() : RequestConfig.copy(defaultConfig);\n"
          + "    requestConfigBuilder.setConnectTimeout(\n"
          + "        connectionTimeout > 0 ? Timeout.ofMilliseconds(connectionTimeout) :"
          + " platformConnectTimeout);\n"
          + "    // Once connected, a call waits for its answer, and a request waits for a pooled"
          + " connection,\n"
          + "    // with no timeout: the client's defaults (and SocketConfig's 3-minute socket"
          + " timeout) would\n"
          + "    // otherwise cut off a call the server is still answering.\n"
          + "    requestConfigBuilder.setResponseTimeout(Timeout.DISABLED);\n"
          + "    requestConfigBuilder.setConnectionRequestTimeout(ConnectionPool.WAIT_FOR_CAPACITY);\n"
          + "    context.setRequestConfig(requestConfigBuilder.build());\n";

  /** Upstream encodes a form with the content type's charset, ISO-8859-1 when it names none. */
  private static final String FORM_CHARSET_FROM_CONTENT_TYPE =
      "      return new UrlEncodedFormEntity(formValues, contentType.getCharset());\n";

  /** A form that names no charset is sent as UTF-8, so non-Latin text is not replaced. */
  private static final String FORM_CHARSET_UTF8_BY_DEFAULT =
      "      // Apache otherwise defaults to ISO-8859-1 and silently replaces non-Latin"
          + " characters.\n"
          + "      Charset charset = contentType.getCharset();\n"
          + "      return new UrlEncodedFormEntity(formValues, charset == null ?"
          + " StandardCharsets.UTF_8 : charset);\n";

  /** Upstream reads every answer, a binary one included, into memory before returning it. */
  private static final String EVERY_ANSWER_READ =
      "    try (CloseableHttpResponse response = httpClient.execute(builder.build(), context)) {\n"
          + "      return processResponse(response, returnType);\n";

  /**
   * A successful binary answer streams to the caller, who closes it; any other answer is processed
   * as upstream processes it. Closing an unfinished stream aborts its response without draining it,
   * and concurrent/repeated closes release it only once.
   */
  private static final String BINARY_ANSWER_STREAMED =
      "    try {\n"
          + "      CloseableHttpResponse response = httpClient.execute(builder.build(), context);\n"
          + "      if (returnType != null && returnType.getType().equals(RawResponse.class)) {\n"
          + "        // The caller reads and closes the reply, whatever its status.\n"
          + "        try {\n"
          + "          lastStatusCode.set(response.getCode());\n"
          + "          lastResponseHeaders.set(transformResponseHeaders(response.getHeaders()));\n"
          + "          @SuppressWarnings(\"unchecked\")\n"
          + "          T raw = (T) new RawResponse(response, lastResponseHeaders.get());\n"
          + "          return raw;\n"
          + "        } catch (IOException | RuntimeException | Error failure) {\n"
          + "          try { response.close(); } catch (IOException closing) {"
          + " failure.addSuppressed(closing); }\n"
          + "          throw failure;\n"
          + "        }\n"
          + "      }\n"
          + "      if (returnType != null && returnType.getType().equals(InputStream.class)\n"
          + "          && isSuccessfulStatus(response.getCode()) && response.getCode() !="
          + " HttpStatus.SC_NO_CONTENT\n"
          + "          && response.getEntity() != null) {\n"
          + "        // A generated streaming operation hands its connection to its caller, who"
          + " closes the stream.\n"
          + "        try {\n"
          + "          lastStatusCode.set(response.getCode());\n"
          + "          lastResponseHeaders.set(transformResponseHeaders(response.getHeaders()));\n"
          + "          @SuppressWarnings(\"unchecked\")\n"
          + "          T stream = (T) new"
          + " java.io.FilterInputStream(response.getEntity().getContent()) {\n"
          + "            private final java.util.concurrent.atomic.AtomicBoolean closed =\n"
          + "                new java.util.concurrent.atomic.AtomicBoolean();\n"
          + "            @Override public void close() throws IOException {\n"
          + "              // Closing an unread entity stream drains it; abort the owned response"
          + " instead.\n"
          + "              if (closed.compareAndSet(false, true)) {\n"
          + "                response.close(org.apache.hc.core5.io.CloseMode.IMMEDIATE);\n"
          + "              }\n"
          + "            }\n"
          + "          };\n"
          + "          return stream;\n"
          + "        } catch (IOException | RuntimeException | Error failure) {\n"
          + "          try { response.close(); } catch (IOException closing) {"
          + " failure.addSuppressed(closing); }\n"
          + "          throw failure;\n"
          + "        }\n"
          + "      }\n"
          + "      try (response) {\n"
          + "        return processResponse(response, returnType);\n"
          + "      }\n";

  /** Upstream's operation calls the client itself, with its own type. */
  private static final String OPERATION_CALL =
      "    {{#returnType}}\n"
          + "    TypeReference<{{{returnType}}}> localVarReturnType = new"
          + " TypeReference<{{{returnType}}}>() {};\n"
          + "    return apiClient.invokeAPI(\n"
          + "    {{/returnType}}\n"
          + "    {{^returnType}}\n"
          + "    apiClient.invokeAPI(\n"
          + "    {{/returnType}}\n";

  /** What we add: the raw method, the reader, and the signature of the method all of them call. */
  private static final String OPERATION_ADDITIONS =
      "    {{#returnType}}return"
          + " {{/returnType}}this.{{operationId}}Call({{#allParams}}{{paramName}},"
          + " {{/allParams}}additionalHeaders, {{#returnType}}new TypeReference<{{{returnType}}}>()"
          + " {}{{/returnType}}{{^returnType}}null{{/returnType}});\n"
          + "  }\n"
          + "\n"
          + "  /**\n"
          + "   * As {@code {{operationId}}}, but returns the reply as it arrives, whatever its"
          + " status: its status, headers and\n"
          + "   * open body. An error status is a reply here, not an exception. Close it when"
          + " done.\n"
          + "   */\n"
          + "  {{#isDeprecated}}\n"
          + "  @Deprecated\n"
          + "  {{/isDeprecated}}\n"
          + "  public ApiClient.RawResponse"
          + " {{operationId}}Raw({{#allParams}}{{>nullable_var_annotations}} {{{dataType}}}"
          + " {{paramName}}, {{/allParams}}Map<String, String> additionalHeaders) throws"
          + " ApiException {\n"
          + "    return this.{{operationId}}Call({{#allParams}}{{paramName}},"
          + " {{/allParams}}additionalHeaders, new TypeReference<ApiClient.RawResponse>() {});\n"
          + "  }\n"
          + "\n"
          + "  {{#returnType}}\n"
          + "  {{^isResponseFile}}\n"
          + "  /** Reads what {@code {{operationId}}} returns from a JSON reply body, without"
          + " holding its text. */\n"
          + "  public {{{returnType}}} {{operationId}}Read(java.io.InputStream reply) throws"
          + " java.io.IOException {\n"
          + "    return apiClient.read(reply, new TypeReference<{{{returnType}}}>() {});\n"
          + "  }\n"
          + "\n"
          + "  {{/isResponseFile}}\n"
          + "  {{/returnType}}\n"
          + "  private <T> T {{operationId}}Call({{#allParams}}{{>nullable_var_annotations}}"
          + " {{{dataType}}} {{paramName}}, {{/allParams}}Map<String, String> additionalHeaders,"
          + " TypeReference<T> localVarReturnType) throws ApiException {\n";

  private static final String OPERATION_RETURN_TYPE =
      "       "
          + " {{#returnType}}localVarReturnType{{/returnType}}{{^returnType}}null{{/returnType}}\n";

  /** Upstream's default client, which retries an idempotent request itself (once, after 1 s). */
  private static final String DEFAULT_CLIENT_RETRIES = "    this(HttpClients.createDefault());\n";

  private static final String DEFAULT_CLIENT_RETRIES_NOTHING =
      "    this(HttpClients.custom().setConnectionManager(new"
          + " ConnectionPool()).disableAutomaticRetries().build());\n";

  private static final String JACKSON_IMPORT = "import com.fasterxml.jackson.annotation.*;\n";

  private static final String JACKSON_AND_RETRY_IMPORTS =
      JACKSON_IMPORT + "import com.forwardmeasure.core.retry.DependencyRetry;\n";

  private static final String CONNECT_TIMEOUT_FIELD = "  protected int connectionTimeout = 0;\n";

  private static final String CONNECT_TIMEOUT_FIELDS =
      CONNECT_TIMEOUT_FIELD
          + "  // The platform's connect timeout, for a request whose caller set none; read when"
          + " the client is\n"
          + "  // made, which refuses a value that cannot be used, naming the variable.\n"
          + "  protected final Timeout platformConnectTimeout =\n"
          + "     "
          + " Timeout.ofMilliseconds(DependencyRetry.configured().connectTimeout().toMillis());\n";

  private static final String CLIENT_DEFAULT_CONNECT =
      "   * A value of 0 means the HTTP client's default connect timeout is used,\n";

  private static final String PLATFORM_DEFAULT_CONNECT =
      "   * A value of 0 means the platform's connect timeout is used\n"
          + "   * (FORWARDMEASURE_DEPENDENCY_RETRY_CONNECT_TIMEOUT, 30 seconds unless set),\n";

  private static final String TYPE_REFERENCE_IMPORT =
      "import {{jacksonPackage}}.core.type.TypeReference;\n";

  private static final String TYPE_REFERENCE_AND_CONSTRAINTS_IMPORTS =
      TYPE_REFERENCE_IMPORT + "import {{jacksonPackage}}.core.StreamReadConstraints;\n";

  private static final String JACKSON3_MAPPER_IMPORT =
      "import tools.jackson.databind.json.JsonMapper;\n";

  private static final String JACKSON3_MAPPER_AND_FACTORY_IMPORTS =
      JACKSON3_MAPPER_IMPORT + "import tools.jackson.core.json.JsonFactory;\n";

  private static final String JACKSON2_MAPPER = "    objectMapper = new ObjectMapper();\n";

  private static final String JACKSON2_MAPPER_READING_WITH_CONSTRAINTS =
      "    // A JSON null given to a member that is a JSON tree leaves it absent (the platform's"
          + " JsonTrees).\n"
          + "    objectMapper = com.forwardmeasure.core.api.JsonTrees.mapper();\n"
          + "    objectMapper.getFactory().setStreamReadConstraints(ApiClient.readConstraints());\n";

  private static final String JACKSON3_MAPPER = "    objectMapper = JsonMapper.builder()\n";

  private static final String JACKSON3_MAPPER_READING_WITH_CONSTRAINTS =
      "    objectMapper = JsonMapper.builder(\n"
          + "       "
          + " JsonFactory.builder().streamReadConstraints(ApiClient.readConstraints()).build())\n";

  private static final String DATE_FORMAT_METHOD =
      "  public static DateFormat buildDefaultDateFormat() {\n";

  private static final String READ_CONSTRAINTS_METHOD =
      "  /**\n"
          + "   * Use the same nesting and numeric parsing safeguards as the servers. Text and"
          + " field names\n"
          + "   * can use the full Java string representation. Document size and token count are"
          + " unrestricted.\n"
          + "   */\n"
          + "  private static StreamReadConstraints readConstraints() {\n"
          + "    return StreamReadConstraints.builder()\n"
          + "        .maxStringLength(Integer.MAX_VALUE)\n"
          + "        .maxNameLength(Integer.MAX_VALUE)\n"
          + "        .maxDocumentLength(-1L)\n"
          + "        .maxTokenCount(-1L)\n"
          + "       "
          + " .maxNestingDepth(com.forwardmeasure.core.api.JsonReadPolicy.MAX_NESTING_DEPTH)\n"
          + "       "
          + " .maxNumberLength(com.forwardmeasure.core.api.JsonReadPolicy.MAX_NUMBER_LENGTH)\n"
          + "        .build();\n"
          + "  }\n"
          + "\n"
          + DATE_FORMAT_METHOD;

  /**
   * Eight changes: a response that is not a success is read for its message only with a body; a
   * null inside free-form JSON is sent (only a model's own null fields are left out); and no clock
   * cuts off a connected call (no read timeout; responses and pooled connections are waited for);
   * and the client retries nothing itself, opening a connection within the platform's connect
   * timeout when its caller set none; and an answer is read with the platform's read constraints
   * (strings and names of any length); and a successful binary answer streams to its caller, who
   * closes it, instead of being read into memory; and the Jackson 2 mapper is the platform's
   * JsonTrees mapper, so a JSON null given to a member that is a JSON tree leaves it absent
   * (ff2f1fc, 18 December 2026); and a form that names no charset is sent as UTF-8 (e4112fc, 21
   * December 2026). Any other difference from upstream fails here.
   */
  @Test
  void ourApacheHttpClientApiClientIsUpstreamsButForItsStatedChanges() throws Exception {
    String upstream = read(UPSTREAM + "ApiClient.mustache");
    for (String fragment :
        new String[] {
          READ_ALWAYS,
          DROP_EVERY_NULL,
          READ_TIMEOUT_FIELD,
          READ_TIMEOUT_ACCESSORS,
          CONNECTED_CALLS_TIMED,
          DEFAULT_CLIENT_RETRIES,
          JACKSON_IMPORT,
          CONNECT_TIMEOUT_FIELD,
          CLIENT_DEFAULT_CONNECT,
          TYPE_REFERENCE_IMPORT,
          JACKSON3_MAPPER_IMPORT,
          JACKSON2_MAPPER,
          JACKSON3_MAPPER,
          DATE_FORMAT_METHOD,
          EVERY_ANSWER_READ,
          FORM_CHARSET_FROM_CONTENT_TYPE
        }) assertEquals(1, upstream.split(Pattern.quote(fragment), -1).length - 1, fragment);
    assertEquals(
        upstream
            .replace(READ_ALWAYS, READ_WHEN_PRESENT)
            .replace(DROP_EVERY_NULL, KEEP_DATA_NULLS)
            .replace(READ_TIMEOUT_FIELD, "")
            .replace(READ_TIMEOUT_ACCESSORS, "")
            .replace(CONNECTED_CALLS_TIMED, CONNECTED_CALLS_WAIT)
            .replace(
                "  public ApiClient() {",
                "{{>connectionPool}}\n{{>rawResponse}}\n  public ApiClient() {")
            .replace(DEFAULT_CLIENT_RETRIES, DEFAULT_CLIENT_RETRIES_NOTHING)
            .replace(JACKSON_IMPORT, JACKSON_AND_RETRY_IMPORTS)
            .replace(CONNECT_TIMEOUT_FIELD, CONNECT_TIMEOUT_FIELDS)
            .replace(CLIENT_DEFAULT_CONNECT, PLATFORM_DEFAULT_CONNECT)
            .replace(TYPE_REFERENCE_IMPORT, TYPE_REFERENCE_AND_CONSTRAINTS_IMPORTS)
            .replace(JACKSON3_MAPPER_IMPORT, JACKSON3_MAPPER_AND_FACTORY_IMPORTS)
            .replace(JACKSON2_MAPPER, JACKSON2_MAPPER_READING_WITH_CONSTRAINTS)
            .replace(JACKSON3_MAPPER, JACKSON3_MAPPER_READING_WITH_CONSTRAINTS)
            .replace(DATE_FORMAT_METHOD, READ_CONSTRAINTS_METHOD)
            .replace(EVERY_ANSWER_READ, BINARY_ANSWER_STREAMED)
            .replace(FORM_CHARSET_FROM_CONTENT_TYPE, FORM_CHARSET_UTF8_BY_DEFAULT),
        body(read(OURS + "ApiClient.mustache")));
  }

  /** No caller can set a read timeout: the generated client has none. */
  @Test
  void ourApiClientHasNoReadTimeout() throws Exception {
    String ours = body(read(OURS + "ApiClient.mustache"));
    assertEquals(-1, ours.indexOf("readTimeout"));
    assertEquals(1, ours.split(Pattern.quote(CONNECTED_CALLS_WAIT), -1).length - 1);
  }

  /**
   * Each operation's request is built in one private method. Taking our additions out of the
   * template gives upstream's back, so nothing else can differ.
   */
  @Test
  void ourOperationsAreUpstreamsButForTheRawMethodAndTheReader() throws Exception {
    String upstream = read(UPSTREAM + "api.mustache");
    String ours = body(read(OURS + "api.mustache"));
    assertEquals(1, ours.split(Pattern.quote(OPERATION_ADDITIONS), -1).length - 1);
    String restored = ours.replace(OPERATION_ADDITIONS, "");
    for (String fragment : new String[] {OPERATION_CALL, OPERATION_RETURN_TYPE})
      assertEquals(1, upstream.split(Pattern.quote(fragment), -1).length - 1, fragment);
    assertEquals(
        upstream
            .replace(OPERATION_CALL, "    return apiClient.invokeAPI(\n")
            .replace(OPERATION_RETURN_TYPE, "        localVarReturnType\n"),
        restored);
  }

  /** The template without its two leading comments: the licence and what it changes. */
  private static String body(String template) {
    int change = template.indexOf("{{! The java generator");
    return template.substring(template.indexOf("}}\n", change) + 3);
  }

  private static String read(String resource) throws Exception {
    try (InputStream stream =
        JavaTemplateSyncTest.class.getClassLoader().getResourceAsStream(resource)) {
      assertNotNull(stream, resource);
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
