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
package com.forwardmeasure.platform.identifiers;

/**
 * A supplied normalized identifier value disagrees with the rule. The message never holds the
 * value: an identifier can be a passport or tax number.
 */
public final class IdentifierValueRefused extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  public IdentifierValueRefused(String message) {
    super(message);
  }
}
