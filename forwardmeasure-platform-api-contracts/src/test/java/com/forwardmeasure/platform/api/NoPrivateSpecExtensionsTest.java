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
package com.forwardmeasure.platform.api;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A spec says what a member is in standard OpenAPI: {@code required} for must-be-present, {@code
 * type: [T, "null"]} for may-be-null, {@code default} for what an absent member means. The
 * generator's templates never read a private flag for those, and a settings catalogue lives in a
 * file of its own, so none of these extensions belongs in a shared contract or a template.
 */
class NoPrivateSpecExtensionsTest {
  private static final Pattern REMOVED =
      Pattern.compile(
          "x-(catalogue-values|streamed-body|absent-is-empty|absent-is-null|omit-if-null|write-null|oks-safe-to-repeat|setting(s-presentation|-paths)?)"
              + "(?![A-Za-z-])\\s*[\":]");

  @Test
  void sharedContractsAndTemplatesCarryNoRemovedExtension() throws IOException {
    Path root = Path.of("src/main/resources/META-INF");
    List<String> found;
    try (Stream<Path> files = Files.walk(root)) {
      found =
          files
              .filter(Files::isRegularFile)
              .filter(
                  p -> {
                    String n = p.getFileName().toString();
                    return n.endsWith(".json")
                        || n.endsWith(".yaml")
                        || n.endsWith(".yml")
                        || n.endsWith(".mustache");
                  })
              .filter(p -> !p.toString().contains("model-contracts"))
              .filter(NoPrivateSpecExtensionsTest::mentionsRemovedExtension)
              .map(Path::toString)
              .toList();
    }
    assertTrue(found.isEmpty(), "private extensions are back in: " + found);
  }

  private static boolean mentionsRemovedExtension(Path p) {
    try {
      return REMOVED.matcher(Files.readString(p)).find();
    } catch (IOException e) {
      throw new IllegalStateException(p.toString(), e);
    }
  }
}
