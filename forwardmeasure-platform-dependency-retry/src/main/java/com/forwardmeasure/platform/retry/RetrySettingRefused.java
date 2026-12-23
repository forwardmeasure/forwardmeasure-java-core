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
package com.forwardmeasure.platform.retry;

/**
 * A retry or back-off setting whose value cannot be used. The process does not start with it: the
 * message names the setting, the value and the rule it breaks, and an unreadable value keeps its
 * parse failure as the cause.
 */
public final class RetrySettingRefused extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  private final String setting;
  private final String value;

  RetrySettingRefused(String setting, String value, String rule, Throwable cause) {
    super(
        setting + " must be " + rule + ", not " + (value == null ? "nothing" : "'" + value + "'"),
        cause);
    this.setting = setting;
    this.value = value;
  }

  /** The setting refused, by its environment variable name. */
  public String setting() {
    return setting;
  }

  /** The value refused; null when there was none. */
  public String value() {
    return value;
  }
}
