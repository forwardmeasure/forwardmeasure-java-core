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

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;

/**
 * An RSA key pair made for one test run: quarkus-oidc verifies tokens with its public key, as a
 * service verifies them with its issuer's, and the test signs its tokens with the private key
 * ({@code test.signing-key}, PKCS #8, Base64). Starts nothing.
 */
public class QuarkusTestSigningKey implements QuarkusTestResourceLifecycleManager {
  static final String SIGNING_KEY = "test.signing-key";

  @Override
  public Map<String, String> start() {
    KeyPair keys;
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      keys = generator.generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("This JVM cannot make an RSA key pair", e);
    }
    Base64.Encoder base64 = Base64.getEncoder();
    return Map.of(
        "quarkus.oidc.public-key",
        base64.encodeToString(keys.getPublic().getEncoded()),
        SIGNING_KEY,
        base64.encodeToString(keys.getPrivate().getEncoded()));
  }

  @Override
  public void stop() {}
}
