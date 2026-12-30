/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.core.followthemoney;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * FtmNames names every schema and property of the pinned release and nothing else. When the release
 * changes, regenerate FtmNames from its schema files and this passes again.
 */
class FtmNamesTest {

  private final FtmModel model = FtmModel.pinned();

  @Test
  void everySchemaIsNamedAndNoOther() {
    assertEquals(new TreeSet<>(model.schemaNames()), names(FtmNames.Schema.class));
  }

  @Test
  void everyPropertyIsNamedAndNoOther() {
    Set<String> properties = new TreeSet<>();
    for (String schema : model.schemaNames()) properties.addAll(model.properties(schema).keySet());
    assertEquals(properties, names(FtmNames.Property.class));
  }

  private static Set<String> names(Class<?> holder) {
    Set<String> names = new TreeSet<>();
    for (Field field : holder.getDeclaredFields()) {
      int modifiers = field.getModifiers();
      if (!Modifier.isStatic(modifiers) || field.getType() != String.class) continue;
      try {
        names.add((String) field.get(null));
      } catch (IllegalAccessException e) {
        throw new IllegalStateException(field.getName(), e);
      }
    }
    return names;
  }
}
