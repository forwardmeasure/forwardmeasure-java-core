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
package com.forwardmeasure.core.outbound;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A reply's status and headers, without its body.
 *
 * @param framed whether the reply says where its body ends. When it does not, the body ends with
 *     the connection, so a reply that was cut short cannot be told from a complete one.
 */
public record ReplyHead(int status, List<Header> headers, boolean framed) {
  /** One header line. */
  public record Header(String name, String value) {
    public Header {
      Objects.requireNonNull(name, "name");
      value = value == null ? "" : value;
    }

    @Override
    public String toString() {
      return "Header[" + name + "]";
    }
  }

  public ReplyHead {
    headers = List.copyOf(headers);
  }

  /** The first value of a header, whatever the case of its name. */
  public Optional<String> first(String name) {
    return headers.stream()
        .filter(header -> header.name().equalsIgnoreCase(name))
        .map(Header::value)
        .findFirst();
  }

  /** Names no header value: a redirect's address can hold a signature or a name. */
  @Override
  public String toString() {
    return "ReplyHead[status=" + status + ", framed=" + framed + "]";
  }
}
