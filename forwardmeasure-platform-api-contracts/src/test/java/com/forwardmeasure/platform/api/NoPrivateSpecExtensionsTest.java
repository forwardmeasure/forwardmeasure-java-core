/*
 * Copyright (c) 2026 ForwardMeasure, Inc. All rights reserved.
 *
 * This file is part of the ForwardMeasure Platform and is
 * proprietary and confidential. Unauthorized copying, modification,
 * distribution or use of this file, via any medium, is strictly
 * prohibited without the prior written permission of
 * ForwardMeasure, Inc.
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
