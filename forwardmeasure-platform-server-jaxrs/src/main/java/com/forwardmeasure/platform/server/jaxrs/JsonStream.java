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

import com.fasterxml.jackson.core.JsonGenerator;
import java.io.IOException;

/**
 * A JSON answer written piece by piece as its content is read, so a service never holds an answer
 * that grows with its data ({@link StreamedJson}). Each call writes the next piece (typically the
 * elements of one page read from a store) and reports whether more follows; the last call writes
 * the document's closing tokens and answers false. A piece is written with the generator's codec,
 * {@link StreamedJson#mapper()}, so each element is exactly the JSON its generated model has.
 */
@FunctionalInterface
public interface JsonStream {
  /**
   * Writes the next piece.
   *
   * @return true while more follows; false once the document is complete
   * @throws IOException when the answer cannot be written or its content cannot be read; the answer
   *     is then cut short and its connection closed, never completed with a part missing
   */
  boolean writeNext(JsonGenerator generator) throws IOException;
}
