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
package com.forwardmeasure.platform.quarkus.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.JsonTrees;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.jwt.build.Jwt;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

/**
 * A Quarkus application in the test process (Quarkus REST with Jackson, quarkus-oidc and this
 * module, as a service has them; no dev services), with a service's HTTP permissions ({@code
 * application.properties}): an open path, everything else needs a verified bearer token. Every
 * refusal Quarkus security makes - in the HTTP layer or in Quarkus REST - is the platform's problem
 * with nothing in the service wiring it, and exactly the requests it refused before are refused.
 */
@QuarkusTest
@WithTestResource(QuarkusTestSigningKey.class)
class QuarkusSecurityProblemsAppTest {
  private final ObjectMapper mapper = JsonTrees.mapper();
  private final HttpClient client = HttpClient.newHttpClient();

  @TestHTTPResource("/")
  URI root;

  @ConfigProperty(name = QuarkusTestSigningKey.SIGNING_KEY)
  String signingKey;

  @Test
  void aRequestWithoutATokenIsTheAuthenticationRequiredProblem() throws Exception {
    assertUnauthorized(send("GET", "v1/entities", null));
  }

  @Test
  void aRequestWithoutATokenForAPathNoResourceServesIsTheAuthenticationRequiredProblem()
      throws Exception {
    assertUnauthorized(send("GET", "v1/no-such-resource", null));
  }

  @Test
  void aTokenThatFailsValidationIsTheAuthenticationRequiredProblem() throws Exception {
    assertUnauthorized(send("GET", "v1/entities", "not-a-valid-token"));
  }

  @Test
  void aTokenThatFailsValidationIsRefusedOnAnOpenPathAsOnSpringAndMicronaut() throws Exception {
    assertUnauthorized(send("GET", "open/health", "not-a-valid-token"));
  }

  @Test
  void aCallerTheRulesRefuseIsTheAccessDeniedProblem() throws Exception {
    HttpResponse<String> response = send("POST", "v1/administration/tenants", validToken());

    assertEquals(403, response.statusCode(), response.body());
    assertProblemContentType(response);
    Problem problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.ACCESS_DENIED.getValue(), problem.getType());
    assertEquals(403, problem.getStatus());
    assertTrue(response.headers().firstValue("WWW-Authenticate").isEmpty());
  }

  @Test
  void theSameRequestsAsBeforeReachTheService() throws Exception {
    assertEquals("entities", send("GET", "v1/entities", validToken()).body());
    assertEquals("up", send("GET", "open/health", null).body());
  }

  private void assertUnauthorized(HttpResponse<String> response) throws Exception {
    assertEquals(401, response.statusCode(), response.body());
    assertProblemContentType(response);
    Problem problem = mapper.readValue(response.body(), Problem.class);
    assertEquals(PlatformProblemType.AUTHENTICATION_REQUIRED.getValue(), problem.getType());
    assertEquals(401, problem.getStatus());
    assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
  }

  private static void assertProblemContentType(HttpResponse<String> response) {
    assertTrue(
        response
            .headers()
            .firstValue("Content-Type")
            .orElseThrow()
            .startsWith("application/problem+json"),
        response.headers().toString());
  }

  /** A token quarkus-oidc verifies, for a caller with no roles. */
  private String validToken() throws Exception {
    PrivateKey key =
        KeyFactory.getInstance("RSA")
            .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(signingKey)));
    return Jwt.issuer("https://issuer.test").subject("caller").expiresIn(300).sign(key);
  }

  private HttpResponse<String> send(String method, String path, String token) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(root.resolve(path))
            .timeout(Duration.ofSeconds(30))
            .method(method, HttpRequest.BodyPublishers.noBody());
    if (token != null) request.header("Authorization", "Bearer " + token);
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
