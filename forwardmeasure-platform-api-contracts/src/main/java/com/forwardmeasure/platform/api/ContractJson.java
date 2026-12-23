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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.AnnotationIntrospector;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.introspect.Annotated;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.introspect.JacksonAnnotationIntrospector;
import com.fasterxml.jackson.databind.introspect.NopAnnotationIntrospector;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.databind.util.TokenBuffer;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.io.Serializable;
import java.lang.invoke.SerializedLambda;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The one codec between a contract's generated model and its JSON, for code that stores or carries
 * a contract body as a tree. The member names are the specification's, never spelled in code.
 *
 * <ul>
 *   <li>Writing leaves out what the model does not set, as the contracts allow ({@link
 *       #writeWithNulls} keeps it as null for a body whose stored form always had it).
 *   <li>Reading refuses a member the contract does not name, unless asked for {@link #readKnown}.
 *   <li>A value the contract leaves to a workflow's author is carried as the tree it is: the same
 *       node, its numbers exact, a stored value's private node included.
 *   <li>A timestamp keeps its full precision, which {@link Date} alone would cut to milliseconds:
 *       set it with {@link Timestamp#from}.
 * </ul>
 */
public final class ContractJson {
  private static final JsonMapper JSON = mapper(JsonInclude.Include.NON_NULL);
  private static final JsonMapper WITH_NULLS = mapper(JsonInclude.Include.ALWAYS);

  /** Between a tree and a map of plain values; no model passes through it. */
  private static final JsonMapper PLAIN = JsonTrees.exactDecimals(JsonMapper.builder()).build();

  private static final JsonMapper KNOWN =
      JSON.rebuild()
          .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .annotationIntrospector(
              AnnotationIntrospector.pair(
                  new Tolerant(), JSON.getDeserializationConfig().getAnnotationIntrospector()))
          .build();

  /** A workflow's expressions give a number where a text is wanted, and a text for a number. */
  private static final JsonMapper GIVEN = given();

  /**
   * The name of the one member of the object {@link #writeMarkingData} puts around every value that
   * is data: no member of a contract or of anybody's data starts with U+0000.
   */
  static final String DATA = "\u0000data";

  /** Writes as {@link #JSON} does, with each value that is data inside a {@link #DATA} object. */
  private static final com.fasterxml.jackson.databind.ObjectMapper MARKING_DATA =
      JSON.copy()
          .registerModule(
              new com.fasterxml.jackson.databind.module.SimpleModule()
                  .setSerializerModifier(
                      new com.fasterxml.jackson.databind.ser.BeanSerializerModifier() {
                        @Override
                        public List<com.fasterxml.jackson.databind.ser.BeanPropertyWriter>
                            changeProperties(
                                com.fasterxml.jackson.databind.SerializationConfig config,
                                com.fasterxml.jackson.databind.BeanDescription bean,
                                List<com.fasterxml.jackson.databind.ser.BeanPropertyWriter>
                                    properties) {
                          properties.replaceAll(
                              property ->
                                  isData(property.getType()) ? new Data(property) : property);
                          return properties;
                        }
                      }));

  /** Each model's own members the contract gives no type: carried past the mapper, never copied. */
  private static final ClassValue<List<BeanPropertyDefinition>> AUTHORED =
      new ClassValue<>() {
        @Override
        protected List<BeanPropertyDefinition> computeValue(Class<?> type) {
          return JSON
              .getDeserializationConfig()
              .introspect(JSON.constructType(type))
              .findProperties()
              .stream()
              .filter(
                  property ->
                      property.getSetter() != null
                          && (property.getSetter().getRawParameterType(0) == Object.class
                              || property.getSetter().getRawParameterType(0) == JsonNode.class))
              .toList();
        }
      };

  private static final ClassValue<Set<String>> NAMES =
      new ClassValue<>() {
        @Override
        protected Set<String> computeValue(Class<?> type) {
          return JSON
              .getDeserializationConfig()
              .introspect(JSON.constructType(type))
              .findProperties()
              .stream()
              .map(BeanPropertyDefinition::getName)
              .collect(Collectors.toUnmodifiableSet());
        }
      };

  private ContractJson() {}

  /**
   * A member of a model, by its getter ({@code Model::getTaskPath}) or, for a record, by its
   * accessor ({@code Progress::candidateIds}).
   */
  @FunctionalInterface
  public interface Member<T> extends Function<T, Object>, Serializable {}

  /**
   * The name the contract gives the member {@code getter} reads, for code that streams a body or
   * checks one before it can be read as its model. A member the contract loses, or renames, stops
   * such code from compiling. Resolved by reflection: keep it in a constant.
   *
   * <p>It also names a member of any type that is stored as JSON by its own annotations (a
   * generated model, or a hand-written record with or without {@code @JsonNaming}), for a database
   * query that looks inside the stored JSON: the query takes the name from here, never as a typed
   * copy, so it follows a rename and cannot ask for a member the type no longer has.
   *
   * @throws IllegalArgumentException if {@code getter} is not a reference to a member's getter
   */
  public static <T> String name(Member<T> getter) {
    try {
      var replace = getter.getClass().getDeclaredMethod("writeReplace");
      replace.setAccessible(true);
      var member = (SerializedLambda) replace.invoke(getter);
      Class<?> type =
          Class.forName(
              member.getImplClass().replace('/', '.'), false, getter.getClass().getClassLoader());
      String method = member.getImplMethodName();
      return JSON
          .getSerializationConfig()
          .introspect(JSON.constructType(type))
          .findProperties()
          .stream()
          .filter(
              property ->
                  property.getGetter() != null && property.getGetter().getName().equals(method)
                      || property.getInternalName().equals(method))
          .map(BeanPropertyDefinition::getName)
          .findFirst()
          .orElseThrow(
              () -> new IllegalArgumentException(type.getName() + "." + method + " is no member"));
    } catch (ReflectiveOperationException unreadable) {
      throw new IllegalArgumentException("Not a reference to a getter", unreadable);
    }
  }

  /** The names of the members the contract gives {@code type}. */
  public static Set<String> names(Class<?> type) {
    return NAMES.get(type);
  }

  /**
   * A model as {@link #write} gives it, except that every value that is data (a member typed Object
   * or JsonNode, or a list or map of them: what a person, a model or a workflow wrote) is put
   * inside an object whose one member is {@link #DATA}. {@link CanonicalJson} reads the mark to
   * keep the nulls of data while it leaves a contract's own null members out. A data member that is
   * unset is written as its contract writes it, with no mark.
   */
  static ObjectNode writeMarkingData(Object model) {
    return MARKING_DATA.valueToTree(Objects.requireNonNull(model, "model"));
  }

  private static boolean isData(com.fasterxml.jackson.databind.JavaType type) {
    if (type.isJavaLangObject() || JsonNode.class.isAssignableFrom(type.getRawClass())) return true;
    return type.isContainerType() && type.getContentType() != null && isData(type.getContentType());
  }

  /** Writes a data member's value inside its {@link #DATA} mark. */
  private static final class Data extends com.fasterxml.jackson.databind.ser.BeanPropertyWriter {
    private static final long serialVersionUID = 1L;

    Data(com.fasterxml.jackson.databind.ser.BeanPropertyWriter member) {
      super(member);
    }

    @Override
    public void serializeAsField(Object bean, JsonGenerator out, SerializerProvider serializers)
        throws Exception {
      Object value = get(bean);
      if (value == null) {
        super.serializeAsField(bean, out, serializers);
        return;
      }
      out.writeFieldName(getName());
      out.writeStartObject();
      out.writeFieldName(DATA);
      // A member with a writer of its own is written by it, as its contract says.
      if (_serializer != null) _serializer.serialize(value, out, serializers);
      else serializers.defaultSerializeValue(value, out);
      out.writeEndObject();
    }
  }

  /**
   * The JSON of {@code model}: the members it sets, and no others.
   *
   * @throws IllegalArgumentException when {@code model} has no contract: a map, a list, an array or
   *     a single value
   */
  public static ObjectNode write(Object model) {
    return object(JSON.valueToTree(requireContract(model, "write")), model);
  }

  /**
   * The text a contract writes {@code value} as, where it is a member's single value: an
   * enumeration's wire value, a date or time in the contract's form, a number or a string. Null for
   * null.
   *
   * @throws IllegalArgumentException when {@code value} is written as an object or an array
   */
  public static String text(Object value) {
    if (value == null) return null;
    JsonNode written = JSON.valueToTree(value);
    if (written.isValueNode() && !written.isNull()) return written.asText();
    throw new IllegalArgumentException(
        "A "
            + value.getClass().getSimpleName()
            + " is written as "
            + written.getNodeType()
            + ", not as a single value");
  }

  /**
   * {@code value}, when it has a contract: a generated model, a record or a JSON tree. A map or a
   * list has none (its members are whatever it holds), so JSON is never built from one.
   *
   * @param use what is done with it, for the refusal: "write", "digest"
   */
  static Object requireContract(Object value, String use) {
    Objects.requireNonNull(value, "model");
    if (value instanceof Map<?, ?>)
      throw new IllegalArgumentException(
          "A map has no contract: " + use + " a generated model, a record or a JSON tree");
    if (value instanceof java.util.Collection<?> || value.getClass().isArray())
      throw new IllegalArgumentException(
          "A list has no contract: "
              + use
              + " a generated model or a record that holds it, or a JSON tree");
    return value;
  }

  private static ObjectNode object(JsonNode written, Object model) {
    if (written instanceof ObjectNode object) return object;
    throw new IllegalArgumentException(
        "A " + model.getClass().getSimpleName() + " is a single value, not a model with members");
  }

  /**
   * {@link #write}'s JSON as UTF-8 bytes: to store or send, never to digest.
   *
   * @throws IllegalArgumentException when {@code model} has no contract, as {@link #write}
   */
  public static byte[] bytes(Object model) {
    try {
      return JSON.writeValueAsBytes(write(model));
    } catch (JsonProcessingException failure) {
      throw new IllegalArgumentException(
          "Cannot write " + model.getClass().getSimpleName(), failure);
    }
  }

  /**
   * The JSON of {@code model}, every member it does not set written as null.
   *
   * @throws IllegalArgumentException when {@code model} has no contract, as {@link #write}
   */
  public static ObjectNode writeWithNulls(Object model) {
    return object(WITH_NULLS.valueToTree(requireContract(model, "write")), model);
  }

  /**
   * {@code json} with the members {@code model} sets added to it or replaced. A member the contract
   * requires is written even when the model leaves it unset, as null: to change some members of a
   * body that has required ones, {@link #read} it, set them, and {@link #write} it.
   */
  public static ObjectNode merge(ObjectNode json, Object model) {
    return json.setAll(write(model));
  }

  /**
   * The {@code type} that {@code json} holds.
   *
   * @throws IllegalArgumentException when {@code json} is not what the contract describes
   */
  public static <T> T read(JsonNode json, Class<T> type) {
    return read(JSON, json, type);
  }

  /**
   * The {@code type} the JSON bytes {@code json} hold, read as {@link #read(JsonNode, Class)}
   * reads.
   *
   * @throws IllegalArgumentException when {@code json} is not JSON, or not what the contract
   *     describes
   */
  public static <T> T read(byte[] json, Class<T> type) {
    return read(JsonTrees.read(json), type);
  }

  /**
   * The {@code type} that {@code json} holds, whatever else it holds: for a stored or received body
   * a later release may have added a member to, which its reader only reads and never writes back.
   *
   * @throws IllegalArgumentException when a member the contract names is not as it describes
   */
  public static <T> T readKnown(JsonNode json, Class<T> type) {
    return read(KNOWN, json, type);
  }

  /**
   * The {@code type} a workflow's author gave as {@code json}: its other members are ignored, and a
   * number or a boolean is the text it is written as, or a text the number it holds, for the
   * author's expressions may give either.
   *
   * @throws IllegalArgumentException when a member the contract names is not as it describes
   */
  public static <T> T readGiven(JsonNode json, Class<T> type) {
    return read(GIVEN, json, type);
  }

  private static <T> T read(JsonMapper mapper, JsonNode json, Class<T> type) {
    Objects.requireNonNull(json, "json");
    if (!(json instanceof ObjectNode object))
      throw new IllegalArgumentException(type.getSimpleName() + " must be an object");
    try {
      List<BeanPropertyDefinition> authored = AUTHORED.get(type);
      ObjectNode members = object;
      for (var property : authored) {
        if (!object.has(property.getName())) continue;
        if (members == object) members = JSON.createObjectNode().setAll(object);
        // The member is put back as given below. A constructor that requires it must still find
        // it, so there it stands as null meanwhile; anywhere else it is left out.
        if (property.hasConstructorParameter()) members.putNull(property.getName());
        else members.remove(property.getName());
      }
      T model = mapper.treeToValue(members, type);
      for (var property : authored) {
        JsonNode value = object.get(property.getName());
        if (value != null) property.getSetter().setValue(model, value);
      }
      return model;
    } catch (JsonProcessingException invalid) {
      throw new IllegalArgumentException(
          "Invalid " + type.getSimpleName() + ": " + invalid.getOriginalMessage(), invalid);
    }
  }

  /** The members of {@code model} it sets, for a store that keeps a body as a map. */
  public static Map<String, Object> members(Object model) {
    return PLAIN.convertValue(write(model), new TypeReference<Map<String, Object>>() {});
  }

  /** The {@code type} a store kept as {@code members} ({@link #members}). */
  public static <T> T fromMembers(Map<String, Object> members, Class<T> type) {
    return readKnown(PLAIN.valueToTree(members), type);
  }

  /**
   * A row of plain values (a source record's cells, a store's map), as the tree a model member
   * carries; null when there is no row.
   */
  public static ObjectNode object(Map<String, ?> row) {
    return row == null ? null : PLAIN.valueToTree(row);
  }

  /**
   * Each value of a row of plain values as a tree, for a model member that is a map of free values;
   * null when there is no row.
   */
  public static Map<String, JsonNode> values(Map<String, ?> row) {
    if (row == null) return null;
    var values = new java.util.LinkedHashMap<String, JsonNode>();
    object(row).properties().forEach(member -> values.put(member.getKey(), member.getValue()));
    return values;
  }

  /**
   * A model member that is a map of free values, as the plain values a library outside the
   * contracts takes (an authorization request's properties); null when there is none.
   */
  public static Map<String, Object> plain(Map<String, JsonNode> values) {
    return values == null
        ? null
        : PLAIN.convertValue(values, new TypeReference<Map<String, Object>>() {});
  }

  /**
   * A generated model leaves an optional member out when it is null, by its own annotation, so a
   * mapper's setting alone would not write it. {@link #writeWithNulls} ignores the annotation's
   * value inclusion and writes every member.
   */
  private static final class WriteEveryMember extends JacksonAnnotationIntrospector {
    @Override
    public JsonInclude.Value findPropertyInclusion(Annotated annotated) {
      return super.findPropertyInclusion(annotated).withValueInclusion(JsonInclude.Include.ALWAYS);
    }
  }

  private static JsonMapper mapper(JsonInclude.Include inclusion) {
    var values = new SimpleModule("contract-values");
    values.addSerializer(JsonNode.class, new Carried());
    values.addSerializer(Date.class, new WriteDate());
    values.addSerializer(BigDecimal.class, new WriteDecimal());
    values.addDeserializer(Object.class, new ReadAuthored());
    values.addDeserializer(Date.class, new ReadDate());
    var builder = JsonMapper.builder();
    for (var number :
        List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
      builder.withCoercionConfig(
          LogicalType.Textual, text -> text.setCoercion(number, CoercionAction.Fail));
    if (inclusion == JsonInclude.Include.ALWAYS)
      builder.annotationIntrospector(new WriteEveryMember());
    return JsonTrees.exactDecimals(builder)
        .addModule(new JavaTimeModule())
        .addModule(values)
        // A number is not a text, nor a text a number: a contract's types are not guessed at.
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .defaultPropertyInclusion(
            JsonInclude.Value.construct(inclusion, JsonInclude.Include.ALWAYS))
        .build();
  }

  /**
   * Passes over the method by which a generated model of a closed schema refuses a member it does
   * not declare, whatever its mapper's own setting. Only {@link #readKnown} does; a model whose
   * schema allows further members still collects them.
   */
  private static final class Tolerant extends NopAnnotationIntrospector {
    private static final long serialVersionUID = 1L;

    @Override
    public Boolean hasAnySetter(Annotated member) {
      return "rejectUndeclaredProperty".equals(member.getName()) ? Boolean.FALSE : null;
    }
  }

  private static JsonMapper given() {
    var builder = KNOWN.rebuild();
    for (var scalar :
        List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
      builder.withCoercionConfig(
          LogicalType.Textual, text -> text.setCoercion(scalar, CoercionAction.TryConvert));
    return builder
        .enable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .enable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .build();
  }

  /** Carries a tree into the tree being written as the node it is. */
  private static final class Carried extends JsonSerializer<JsonNode> {
    @Override
    public void serialize(JsonNode value, JsonGenerator out, SerializerProvider provider)
        throws IOException {
      if (out instanceof TokenBuffer tree) tree.writeEmbeddedObject(value);
      else value.serialize(out, provider);
    }

    @Override
    public void serializeWithType(
        JsonNode value, JsonGenerator out, SerializerProvider provider, TypeSerializer ignored)
        throws IOException {
      serialize(value, out, provider);
    }
  }

  /** Reads a value the contract gives no type as the tree it is. */
  private static final class ReadAuthored extends JsonDeserializer<Object> {
    @Override
    public Object deserialize(JsonParser in, DeserializationContext context) throws IOException {
      return context.readTree(in);
    }

    @Override
    public Object getNullValue(DeserializationContext context) {
      return NullNode.getInstance();
    }
  }

  private static final class WriteDate extends JsonSerializer<Date> {
    @Override
    public void serialize(Date value, JsonGenerator out, SerializerProvider provider)
        throws IOException {
      out.writeString(value.toInstant().toString());
    }
  }

  /** A whole number is the whole-number node it is read back as; its digits are the same. */
  private static final class WriteDecimal extends JsonSerializer<BigDecimal> {
    @Override
    public void serialize(BigDecimal value, JsonGenerator out, SerializerProvider provider)
        throws IOException {
      if (value.scale() == 0 && value.unscaledValue().bitLength() < Long.SIZE)
        out.writeNumber(value.longValueExact());
      else out.writeNumber(value);
    }
  }

  private static final class ReadDate extends JsonDeserializer<Date> {
    @Override
    public Date deserialize(JsonParser in, DeserializationContext context) throws IOException {
      String text = in.getValueAsString();
      try {
        return Timestamp.from(OffsetDateTime.parse(text).toInstant());
      } catch (RuntimeException invalid) {
        return (Date) context.handleWeirdStringValue(Date.class, text, "not an RFC 3339 date-time");
      }
    }
  }
}
