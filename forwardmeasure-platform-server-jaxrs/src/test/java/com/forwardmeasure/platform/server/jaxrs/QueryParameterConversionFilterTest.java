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
package com.forwardmeasure.platform.server.jaxrs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.QueryParam;
import java.lang.annotation.Annotation;
import java.time.DayOfWeek;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@link QueryParameterConversionFilter}'s conversions, each the way the runtimes convert the type.
 * The services' API contract tests drive the filter over HTTP on all three frameworks.
 */
final class QueryParameterConversionFilterTest {

  /** Shaped like an OpenAPI-generated enum: lowercase wire values, converted by fromValue. */
  enum GeneratedStatus {
    IN_REVIEW("in_review"),
    PUBLISHED("published");

    private final String value;

    GeneratedStatus(String value) {
      this.value = value;
    }

    public static GeneratedStatus fromValue(String value) {
      for (GeneratedStatus status : values()) {
        if (status.value.equals(value)) {
          return status;
        }
      }
      throw new IllegalArgumentException("Unexpected value '" + value + "'");
    }
  }

  interface Overview {
    void overview(
        @QueryParam("status") List<GeneratedStatus> status,
        @QueryParam("derivation_kind") Set<GeneratedStatus> derivationKind,
        @QueryParam("scope") String scope);
  }

  /** A List and a Set parameter - {@code uniqueItems: true} - are both checked item by item. */
  @Test
  void aListOrSetParameterIsCheckedByItsElementType() throws NoSuchMethodException {
    var types =
        Overview.class
            .getMethod("overview", List.class, Set.class, String.class)
            .getGenericParameterTypes();
    assertEquals(GeneratedStatus.class, QueryParameterConversionFilter.elementType(types[0]));
    assertEquals(GeneratedStatus.class, QueryParameterConversionFilter.elementType(types[1]));
    assertNull(QueryParameterConversionFilter.elementType(types[2]));
  }

  @Test
  void numbersConvertOnlyWhenTheyAreNumbersOfTheirSize() {
    assertTrue(QueryParameterConversionFilter.converts(Integer.class, "32"));
    assertTrue(QueryParameterConversionFilter.converts(int.class, "-1"));
    assertFalse(QueryParameterConversionFilter.converts(Integer.class, "many"));
    assertFalse(QueryParameterConversionFilter.converts(int.class, "4294967296"));
    assertTrue(QueryParameterConversionFilter.converts(Long.class, "4294967296"));
    assertFalse(QueryParameterConversionFilter.converts(long.class, "1.5"));
  }

  @Test
  void aUuidConvertsOnlyWhenItIsOne() {
    assertTrue(QueryParameterConversionFilter.converts(UUID.class, UUID.randomUUID().toString()));
    assertFalse(QueryParameterConversionFilter.converts(UUID.class, "not-a-uuid"));
  }

  @Test
  void aGeneratedEnumConvertsFromItsWireValues() {
    assertTrue(QueryParameterConversionFilter.converts(GeneratedStatus.class, "in_review"));
    assertFalse(QueryParameterConversionFilter.converts(GeneratedStatus.class, "IN_REVIEW"));
    assertFalse(QueryParameterConversionFilter.converts(GeneratedStatus.class, "retired"));
  }

  @Test
  void aPlainEnumConvertsFromItsConstantNames() {
    assertTrue(QueryParameterConversionFilter.converts(DayOfWeek.class, "MONDAY"));
    assertFalse(QueryParameterConversionFilter.converts(DayOfWeek.class, "monday"));
  }

  /** A date-time is any RFC 3339 timestamp: any offset, any fraction of a second, or none. */
  @Test
  void aDateTimeConvertsOnlyFromRfc3339() {
    for (Class<?> type : new Class<?>[] {Date.class, OffsetDateTime.class}) {
      assertTrue(QueryParameterConversionFilter.converts(type, "2026-10-03T12:00:00Z"));
      assertTrue(QueryParameterConversionFilter.converts(type, "2026-10-03T12:00:00.123456+02:00"));
      assertFalse(QueryParameterConversionFilter.converts(type, "2026-10-03"));
      assertFalse(QueryParameterConversionFilter.converts(type, "yesterday"));
    }
  }

  @Test
  void anyOtherTypeIsLeftToTheRuntime() {
    assertTrue(QueryParameterConversionFilter.converts(String.class, "anything"));
  }

  interface Paged {
    void page(
        @QueryParam("cursor") @Size(min = 1, max = 1024) String cursor,
        @QueryParam("engine_id") @Pattern(regexp = "^[a-z][a-z0-9-]*$") String engineId,
        @QueryParam("subject_actor") @Size(max = 2048) String subjectActor,
        @QueryParam("name") @Pattern(regexp = "^[a-z]*$") String name);
  }

  private static Annotation[] constraints(int index) throws NoSuchMethodException {
    return Paged.class.getMethod("page", String.class, String.class, String.class, String.class)
        .getParameterAnnotations()[index];
  }

  /**
   * Quarkus binds {@code ?cursor=} as null, so only this filter sees the empty value: it is refused
   * with bean validation's own wording, as Jersey and Micronaut refuse it.
   */
  @Test
  void anEmptyValueIsRefusedWhereTheParametersConstraintsRefuseIt() throws NoSuchMethodException {
    var size = QueryParameterConversionFilter.emptyValueRefusal("cursor", constraints(0));
    assertEquals(
        List.of("cursor", PlatformViolationCode.SIZE_OUT_OF_RANGE.getValue()),
        List.of(size.getField(), size.getCode()));
    assertEquals("size must be between 1 and 1024", size.getMessage());
    var pattern = QueryParameterConversionFilter.emptyValueRefusal("name", constraints(1));
    assertEquals(
        List.of("name", PlatformViolationCode.PATTERN_MISMATCH.getValue()),
        List.of(pattern.getField(), pattern.getCode()));
    assertEquals("must match \"^[a-z][a-z0-9-]*$\"", pattern.getMessage());
  }

  @Test
  void anEmptyValueIsLeftAloneWhereTheConstraintsAcceptIt() throws NoSuchMethodException {
    assertNull(QueryParameterConversionFilter.emptyValueRefusal("q", constraints(2)));
    assertNull(QueryParameterConversionFilter.emptyValueRefusal("q", constraints(3)));
    assertNull(QueryParameterConversionFilter.emptyValueRefusal("q", new Annotation[0]));
  }
}
