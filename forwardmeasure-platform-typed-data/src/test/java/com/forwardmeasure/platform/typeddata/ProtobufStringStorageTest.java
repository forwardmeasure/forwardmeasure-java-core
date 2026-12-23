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
