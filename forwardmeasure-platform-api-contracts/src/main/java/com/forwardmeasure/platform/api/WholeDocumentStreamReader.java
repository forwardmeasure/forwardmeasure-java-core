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
package com.forwardmeasure.platform.api;

import java.io.StringReader;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.reader.ReaderException;
import org.yaml.snakeyaml.reader.StreamReader;
import org.yaml.snakeyaml.scanner.Constant;

/**
 * SnakeYAML's {@link StreamReader} over a document already held in memory, in linear time.
 *
 * <p>The stock reader pulls its input 1 KiB at a time into a window of code points not yet consumed
 * and copies that whole window on every pull. Inside one token - a long unbroken run in a plain or
 * quoted scalar, a long line of a block scalar - nothing is consumed until the token ends, so a
 * token of n characters costs n/1024 copies of up to n code points: an 8 MB line takes ~15 s, a 64
 * MB one ~16 minutes. Here the document is decoded to code points once and every operation indexes
 * into that array. Positions, line and column counting, marks and the printable-character rule are
 * the stock reader's. A non-printable character fails the parse when the scanner reaches it, as
 * with the stock reader, so Jackson reports it as a parse error at that position.
 */
final class WholeDocumentStreamReader extends StreamReader {
  private static final String NAME = "'reader'";

  private final int[] codePoints;
  // The first non-printable code point, or the length when there is none.
  private final int printableEnd;
  private int pointer;
  private int index;
  private int documentIndex;
  private int line;
  private int column;

  WholeDocumentStreamReader(String document) {
    super(new StringReader(""));
    this.codePoints = document.codePoints().toArray();
    int end = 0;
    while (end < codePoints.length && isPrintable(codePoints[end])) end++;
    this.printableEnd = end;
  }

  /** Fails when reading up to {@code end} would reach a non-printable code point. */
  private void requirePrintableTo(int end) {
    if (end > printableEnd) {
      throw new ReaderException(
          NAME, printableEnd, codePoints[printableEnd], "special characters are not allowed");
    }
  }

  @Override
  public Mark getMark() {
    return new Mark(NAME, index, line, column, codePoints, pointer);
  }

  @Override
  public void forward() {
    forward(1);
  }

  @Override
  public void forward(int length) {
    for (int i = 0; i < length && pointer < codePoints.length; i++) {
      requirePrintableTo(pointer + 1);
      int c = codePoints[pointer++];
      index++;
      documentIndex++;
      if (Constant.LINEBR.has(c)
          || (c == '\r' && pointer < codePoints.length && codePoints[pointer] != '\n')) {
        line++;
        column = 0;
      } else if (c != 0xFEFF) {
        column++;
      }
    }
  }

  @Override
  public int peek() {
    return peek(0);
  }

  @Override
  public int peek(int offset) {
    if (pointer + offset >= codePoints.length) {
      return '\0';
    }
    requirePrintableTo(pointer + offset + 1);
    return codePoints[pointer + offset];
  }

  @Override
  public String prefix(int length) {
    if (length == 0) {
      return "";
    }
    int available = Math.min(length, codePoints.length - pointer);
    requirePrintableTo(pointer + available);
    return new String(codePoints, pointer, available);
  }

  @Override
  public String prefixForward(int length) {
    String prefix = prefix(length);
    pointer += length;
    index += length;
    documentIndex += length;
    // A prefix never contains a line break.
    column += length;
    return prefix;
  }

  @Override
  public int getColumn() {
    return column;
  }

  @Override
  public int getDocumentIndex() {
    return documentIndex;
  }

  @Override
  public void resetDocumentIndex() {
    documentIndex = 0;
  }

  @Override
  public int getIndex() {
    return index;
  }

  @Override
  public int getLine() {
    return line;
  }
}
