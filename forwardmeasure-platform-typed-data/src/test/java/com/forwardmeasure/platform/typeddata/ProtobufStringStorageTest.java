/*
 * Copyright (c) 2026 ForwardMeasure, Inc. All rights reserved.
 *
 * This file is part of ForwardMeasure Platform and is
 * proprietary and confidential. Unauthorized copying, modification,
 * distribution or use of this file, via any medium, is strictly
 * prohibited without the prior written permission of
 * ForwardMeasure, Inc.
 */
package com.forwardmeasure.platform.typeddata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.protobuf.Api;
import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Value;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProtobufStringStorageTest {
  private static final class ApplicationModel {
    private Object name_;

    public String getName() {
      return name_.toString();
    }

    public ByteString getNameBytes() {
      return ByteString.copyFromUtf8(name_.toString());
    }
  }

  @Test
  void onlyLazyStringStorageInProtocMessagesAndBuildersIsExempt() {
    assertEquals(
        FieldDescriptor.Type.STRING, Api.getDescriptor().findFieldByName("name").getType());
    var classes =
        new ClassFileImporter()
            .importClasses(
                Api.class,
                Api.Builder.class,
                Value.class,
                Value.Builder.class,
                ApplicationModel.class);
    var findings =
        TypedDataRules.ourDataIsTyped().evaluate(classes).getFailureReport().getDetails();
    for (String field : List.of("ApplicationModel.name_", "Value.kind_", "Value$Builder.kind_")) {
      assertTrue(findings.stream().anyMatch(line -> line.contains(field + " holds ")), field);
    }
    assertEquals(3, findings.size(), String.join("\n", findings));
  }
}
