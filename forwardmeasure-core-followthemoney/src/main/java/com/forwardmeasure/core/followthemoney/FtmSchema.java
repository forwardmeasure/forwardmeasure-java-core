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

import java.util.List;
import java.util.Map;

/**
 * One FtM schema as its file defines it: its own properties only; {@link FtmModel} resolves
 * inheritance.
 *
 * @param name the schema's name, e.g. {@code Person}
 * @param label its label
 * @param isAbstract true for a schema no entity may have (e.g. {@code Thing}, {@code Interval})
 * @param extendsNames the schemata it extends directly
 * @param edge for an interval schema drawn as an edge, its source and target properties; else null
 * @param ownProperties the properties this file defines
 */
public record FtmSchema(
    String name,
    String label,
    boolean isAbstract,
    List<String> extendsNames,
    Edge edge,
    Map<String, FtmProperty> ownProperties) {

  /** The properties an edge schema draws from and to. */
  public record Edge(String source, String target) {}
}
