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
package com.forwardmeasure.platform.api.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.forwardmeasure.platform.api.LinearYamlFactory;
import org.junit.jupiter.api.Test;

/**
 * A product's copy of the setting definition schemas, presentation included, must stay the same as
 * agent-settings-v1's, so its generated clients keep everything the shared settings form reads.
 */
public abstract class SharedAgentSettingsSchemaContract {
  protected abstract String productDocument();

  @Test
  public final void publishedSettingDefinitionsMatchTheSharedContract() throws Exception {
    try (var source = getClass().getResourceAsStream(productDocument());
        var canonical =
            getClass()
                .getResourceAsStream("/META-INF/forwardmeasure/openapi/agent-settings-v1.json")) {
      assertNotNull(source, productDocument());
      assertNotNull(canonical, "Agent settings contract missing from the dependency artifact");
      var actual = LinearYamlFactory.mapper().readTree(source).path("components").path("schemas");
      var expected =
          com.forwardmeasure.platform.api.JsonTrees.mapper()
              .readTree(canonical)
              .path("components")
              .path("schemas");
      for (String name :
          new String[] {
            "SettingRange",
            "SettingDefinition",
            "SettingPresentation",
            "SettingGroup",
            "SettingPresetSet",
            "SettingPresetOption",
            "SettingPresetMembership",
            "SettingPresetValue",
            "SettingImportanceLevel",
            "SettingToggle"
          }) assertEquals(expected.required(name), actual.required(name), name);
    }
  }
}
