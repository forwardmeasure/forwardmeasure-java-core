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
package com.forwardmeasure.platform.identifiers;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A text's bundle references could not be rendered: an alias its bundle does not declare, a
 * malformed token, or a reference the renderer may not pin. It names every reason at once, so an
 * author sees them all in one refusal.
 */
public final class BundleAliasRefused extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  private final List<String> reasons;

  public BundleAliasRefused(Set<String> reasons) {
    super("Bundle references refused: " + String.join("; ", reasons));
    this.reasons = List.copyOf(Objects.requireNonNull(reasons, "reasons"));
  }

  /** Every reason, one per refused reference. */
  public List<String> reasons() {
    return reasons;
  }
}
