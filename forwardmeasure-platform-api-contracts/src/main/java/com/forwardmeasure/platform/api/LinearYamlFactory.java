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

import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.ObjectCodec;
import com.fasterxml.jackson.core.io.IOContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactoryBuilder;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;
import java.io.CharArrayReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.math.BigInteger;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.ScalarEvent;
import org.yaml.snakeyaml.parser.ParserImpl;

/**
 * A {@link YAMLFactory} whose parsers read through {@link WholeDocumentStreamReader}: linear in the
 * document's size however long any one line or scalar is, where the stock reader is quadratic in
 * the longest. It also reads plain scalars by YAML 1.2's core schema rather than SnakeYAML's 1.1
 * one. Everything else - features, limits, the parse itself - is the configured factory's. Uses the
 * {@code YAMLParser} constructor Jackson provides for replacing SnakeYAML's parser.
 */
public final class LinearYamlFactory extends YAMLFactory {
  private static final long serialVersionUID = 1L;

  /** A factory configured as {@code builder} would build it. */
  public LinearYamlFactory(YAMLFactoryBuilder builder) {
    super(builder);
  }

  /**
   * What {@code new YAMLFactory()} is, read by YAML 1.2 in linear time. Built from a constructed
   * factory, not {@code YAMLFactory.builder()}: the two differ (a bare {@code ---} document reads
   * as null from the former, as an empty string from the latter).
   */
  public static LinearYamlFactory create() {
    return new LinearYamlFactory(new YAMLFactory().rebuild());
  }

  /** A mapper over {@link #create()}: the one way to read YAML in the platform. */
  public static ObjectMapper mapper() {
    return new ObjectMapper(create());
  }

  /**
   * A builder starting from what {@code new YAMLFactory()} is, for a factory with other features.
   */
  public static YAMLFactoryBuilder builder() {
    return new YAMLFactory().rebuild();
  }

  /** A mapper builder over {@link #create()}, for a mapper with other features. */
  public static YAMLMapper.Builder mapperBuilder() {
    return YAMLMapper.builder(create());
  }

  private LinearYamlFactory(LinearYamlFactory source, ObjectCodec codec) {
    super(source, codec);
  }

  @Override
  public LinearYamlFactory copy() {
    return new LinearYamlFactory(this, null);
  }

  @Override
  protected YAMLParser _createParser(InputStream in, IOContext ctxt) throws IOException {
    return parser(_createReader(in, null, ctxt), ctxt);
  }

  @Override
  protected YAMLParser _createParser(Reader r, IOContext ctxt) throws IOException {
    return parser(r, ctxt);
  }

  @Override
  protected YAMLParser _createParser(
      char[] data, int offset, int len, IOContext ctxt, boolean recyclable) throws IOException {
    return parser(new CharArrayReader(data, offset, len), ctxt);
  }

  @Override
  protected YAMLParser _createParser(byte[] data, int offset, int len, IOContext ctxt)
      throws IOException {
    return parser(_createReader(data, offset, len, null, ctxt), ctxt);
  }

  private YAMLParser parser(Reader reader, IOContext ctxt) throws IOException {
    LoaderOptions options = _loaderOptions == null ? new LoaderOptions() : _loaderOptions;
    return new Parser(
        ctxt,
        _parserFeatures,
        _yamlParserFeatures,
        _objectCodec,
        reader,
        new ParserImpl(new WholeDocumentStreamReader(read(reader, options)), options));
  }

  /** The whole input, refused once it passes the code point limit (a code point is 1-2 chars). */
  private static String read(Reader reader, LoaderOptions options) throws IOException {
    long limit = 2L * options.getCodePointLimit() + 2;
    StringBuilder document = new StringBuilder();
    char[] buffer = new char[64 * 1024];
    for (int read; (read = reader.read(buffer)) != -1; ) {
      document.append(buffer, 0, read);
      if (document.length() > limit) {
        throw new YAMLException(
            "The incoming YAML document exceeds the limit: "
                + options.getCodePointLimit()
                + " code points.");
      }
    }
    return document.toString();
  }

  private static final class Parser extends YAMLParser {
    Parser(
        IOContext ctxt,
        int parserFeatures,
        int formatFeatures,
        ObjectCodec codec,
        Reader reader,
        ParserImpl yamlParser) {
      super(ctxt, parserFeatures, formatFeatures, codec, reader, yamlParser);
    }

    private static final Pattern DECIMAL = Pattern.compile("[-+]?[0-9]+");
    private static final Pattern HEX = Pattern.compile("0x[0-9a-fA-F]+");
    private static final Pattern OCTAL = Pattern.compile("0o[0-7]+");
    private static final Pattern FLOAT =
        Pattern.compile("[-+]?(\\.[0-9]+|[0-9]+(\\.[0-9]*)?)([eE][-+]?[0-9]+)?");

    /**
     * Plain scalars resolve by the YAML 1.2 core schema, not SnakeYAML's 1.1 one: only {@code true}
     * and {@code false} are booleans (so {@code on}, {@code yes}, {@code no} and the country code
     * {@code NO} stay text), {@code 0777} is the decimal 777 ({@code 0o777} is octal), and {@code
     * 0b11}, {@code 1_000} and {@code 1:30} are text. A quoted, block or explicitly tagged scalar
     * is read as before.
     */
    @Override
    protected JsonToken _decodeScalar(ScalarEvent scalar) throws IOException {
      String value = scalar.getValue();
      String tag = scalar.getTag();
      if (value.isEmpty()
          || (tag != null && !tag.equals("!"))
          || !scalar.getImplicit().canOmitTagInPlainScalar()) {
        return super._decodeScalar(scalar);
      }
      _textValue = value;
      _cleanedTextValue = null;
      switch (value) {
        case "~", "null", "Null", "NULL":
          return JsonToken.VALUE_NULL;
        case "true", "True", "TRUE":
          return JsonToken.VALUE_TRUE;
        case "false", "False", "FALSE":
          return JsonToken.VALUE_FALSE;
        default:
          break;
      }
      char first = value.charAt(0);
      if (!(first == '-' || first == '+' || first == '.' || (first >= '0' && first <= '9'))) {
        return JsonToken.VALUE_STRING;
      }
      if (DECIMAL.matcher(value).matches()) {
        String decimal = withoutLeadingZeros(value);
        _textValue = decimal;
        return _decodeNumberScalar(decimal, decimal.length());
      }
      if (HEX.matcher(value).matches()) {
        return _decodeNumberScalar(value, value.length());
      }
      if (OCTAL.matcher(value).matches()) {
        String decimal = new BigInteger(value.substring(2), 8).toString();
        _textValue = decimal;
        return _decodeNumberScalar(decimal, decimal.length());
      }
      if (FLOAT.matcher(value).matches()) {
        _numTypesValid = 0;
        _cleanedTextValue = value;
        return JsonToken.VALUE_NUMBER_FLOAT;
      }
      return JsonToken.VALUE_STRING;
    }

    /**
     * The digits of a decimal integer without the leading zeros SnakeYAML's reader reads as octal.
     */
    private static String withoutLeadingZeros(String decimal) {
      int sign = decimal.charAt(0) == '-' || decimal.charAt(0) == '+' ? 1 : 0;
      int digit = sign;
      while (digit < decimal.length() - 1 && decimal.charAt(digit) == '0') {
        digit++;
      }
      return decimal.substring(0, sign) + decimal.substring(digit);
    }
  }
}
