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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.platform.api.model.Payload;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The generated Payload model under bean validation, as every service endpoint applies it. A JSON
 * Schema pattern matches anywhere in the value, but a generated {@code @Pattern} must match the
 * whole value, so the URI pattern has to describe the whole URI: a prefix alone refuses every real
 * reference (an Indexical evidence import refused a stored indictment this way).
 */
class PayloadValidationTest {

  private static final String SHA256 = "a".repeat(64);

  private static ValidatorFactory factory;
  private static Validator validator;

  @BeforeAll
  static void createValidator() {
    factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @AfterAll
  static void closeValidator() {
    factory.close();
  }

  private static final String TENANT = "3f2b8c1e-5d4a-4e6f-9a7b-1c2d3e4f5a6b";

  @Test
  void acceptsAStoredReference() {
    assertEquals(Set.of(), uriViolations("fwm-object://" + TENANT + "/sha256/" + SHA256));
  }

  @Test
  void acceptsInlineContentWithAndWithoutParameters() {
    assertEquals(Set.of(), uriViolations("data:text/plain;base64,aGVsbG8="));
    assertEquals(Set.of(), uriViolations("data:text/plain;charset=utf-8;base64,aGk="));
    assertEquals(Set.of(), uriViolations("data:application/json;base64,"));
    assertEquals(Set.of(), uriViolations("data:text/plain;name=a%20b%22c;base64,YWJj"));
  }

  @Test
  void acceptsTheLargestInlineContentTheContractAllows() {
    String prefix = "data:application/octet-stream;base64,";
    String uri = prefix + "A".repeat(1048576 - prefix.length());
    assertEquals(Set.of(), uriViolations(uri));
  }

  @Test
  void refusesLocationsAndOtherSchemes() {
    for (String uri :
        new String[] {
          "https://example.com/evidence.pdf",
          "gs://bucket/" + SHA256,
          "s3://bucket/" + SHA256,
          "fwm-object://",
          "data:",
          "fwm-object-x://" + TENANT + "/sha256/" + SHA256
        }) assertTrue(uriViolations(uri).contains("uri"), uri);
  }

  @Test
  void refusesAMalformedStoredReference() {
    for (String uri :
        new String[] {
          "fwm-object://" + TENANT.toUpperCase(java.util.Locale.ROOT) + "/sha256/" + SHA256,
          "fwm-object://justice/sha256/" + SHA256,
          "fwm-object://" + TENANT + "/sha256/" + SHA256.substring(1),
          "fwm-object://" + TENANT + "/sha256/" + "A".repeat(64),
          "fwm-object://" + TENANT + "/md5/" + SHA256,
          "fwm-object://" + TENANT + "/sha256/" + SHA256 + "/extra",
          "fwm-object://" + TENANT + "/sha256/" + SHA256 + "?x=1"
        }) assertTrue(uriViolations(uri).contains("uri"), uri);
  }

  @Test
  void refusesMalformedInlineContent() {
    for (String uri :
        new String[] {
          "data:text/plain,hello",
          "data:text/plain;base64,aGVs bG8=",
          "data:;base64,aGVsbG8=",
          "data:text;base64,aGVsbG8=",
          "data:text/plain;base64,aGVsbG8===",
          "data:text/plain;name=a b;base64,YWJj",
          "data:text/plain;name=a%2fb;base64,YWJj",
          "data:text/plain;base64,aGVsbG8=\n"
        }) assertTrue(uriViolations(uri).contains("uri"), uri);
  }

  private static Set<String> uriViolations(String uri) {
    Payload payload = new Payload().uri(uri).mediaType("text/plain").length(5L).sha256(SHA256);
    Set<ConstraintViolation<Payload>> violations = validator.validate(payload);
    return violations.stream()
        .map(violation -> violation.getPropertyPath().toString())
        .collect(Collectors.toSet());
  }
}
