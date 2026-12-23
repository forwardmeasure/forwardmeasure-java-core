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

import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Violation;
import jakarta.annotation.Priority;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Refuses a query parameter the runtime couldn't convert to its declared type - an enum value it
 * doesn't know, a number or UUID that isn't one, a date-time that isn't RFC 3339 - as the 400
 * problem naming the parameter and the rejected value, before the runtime tries. Left to the
 * runtime it's a 404 (JAX-RS's rule for a query parameter it can't convert, which Quarkus and
 * Jersey follow), while Micronaut answered 400 naming nothing; the platform's API contracts answer
 * a request they can't use with 400 (list and search operations declare no 404). Path parameters
 * are left alone: an id that doesn't convert is still a 404. {@code
 * MicronautConversionErrorProblemHandler} gives Micronaut the same answers.
 *
 * <p>UUID headers receive the same named 400 problem before runtime conversion.
 *
 * <p>Looks the parameters up on every declaration of the matched method, as {@link
 * ConstraintViolationProblems} does: a generated interface carries the {@code @QueryParam}s, its
 * implementation doesn't.
 */
@Provider
@Priority(Priorities.USER)
public class QueryParameterConversionFilter implements ContainerRequestFilter {
  private static final Logger LOG = LoggerFactory.getLogger(QueryParameterConversionFilter.class);

  @Context ResourceInfo resource;

  @Override
  public void filter(ContainerRequestContext request) {
    Method method = resource == null ? null : resource.getResourceMethod();
    if (method == null) {
      return;
    }
    List<Violation> violations = new ArrayList<>();
    var query = request.getUriInfo().getQueryParameters();
    Type[] types = method.getGenericParameterTypes();
    for (int index = 0; index < types.length; index++) {
      String name = parameterName(resource.getResourceClass(), method, index, QueryParam.class);
      var values = query;
      if (name == null && types[index] == UUID.class) {
        name = parameterName(resource.getResourceClass(), method, index, HeaderParam.class);
        if (name != null) values = request.getHeaders();
      }
      if (name == null || !values.containsKey(name)) {
        continue;
      }
      Class<?> element = elementType(types[index]);
      boolean list = element != null;
      Annotation[] constraints =
          list
              ? new Annotation[0]
              : parameterAnnotations(resource.getResourceClass(), method, index);
      for (String value : values.get(name)) {
        Violation emptyRefusal = value.isEmpty() ? emptyValueRefusal(name, constraints) : null;
        if (emptyRefusal != null) {
          violations.add(emptyRefusal);
          continue;
        }
        // A collection parameter is form-style, explode: false - comma-separated - in the contract.
        for (String item : list ? value.split(",", -1) : new String[] {value}) {
          if (!converts(list ? element : raw(types[index]), item)) {
            violations.add(
                RequestProblems.violation(name, PlatformViolationCode.INVALID_VALUE, value));
            break;
          }
        }
      }
    }
    if (!violations.isEmpty()) {
      var problem = RequestProblems.badRequest(violations);
      ProblemLog.answered(
          LOG,
          request.getMethod() + " /" + request.getUriInfo().getPath().replaceFirst("^/", ""),
          request.getHeaderString(ProblemLog.CORRELATION_HEADER),
          problem,
          null);
      request.abortWith(
          Response.status(Response.Status.BAD_REQUEST)
              .type("application/problem+json")
              .entity(problem)
              .build());
    }
  }

  /**
   * The element class of a collection parameter - {@code List<E>}, or {@code Set<E>} for {@code
   * uniqueItems: true}; null for any other parameter.
   */
  static Class<?> elementType(Type type) {
    if (type instanceof ParameterizedType parameterized
        && parameterized.getRawType() instanceof Class<?> raw
        && Collection.class.isAssignableFrom(raw)
        && parameterized.getActualTypeArguments()[0] instanceof Class<?> element) {
      return element;
    }
    return null;
  }

  private static Class<?> raw(Type type) {
    return type instanceof ParameterizedType parameterized
        ? (Class<?>) parameterized.getRawType()
        : (Class<?>) type;
  }

  /** Whether {@code value} converts to {@code type} the way the runtimes convert it. */
  static boolean converts(Class<?> type, String value) {
    try {
      if (type == Integer.class || type == int.class) {
        Integer.valueOf(value);
      } else if (type == Long.class || type == long.class) {
        Long.valueOf(value);
      } else if (type == UUID.class) {
        UUID.fromString(value);
      } else if (type == Date.class
          || type == OffsetDateTime.class
          || type == java.time.Instant.class) {
        // A date-time parameter is any RFC 3339 timestamp: an offset, any fraction of a second.
        OffsetDateTime.parse(value);
      } else if (type.isEnum()) {
        return enumConstant(type, value);
      }
      return true;
    } catch (IllegalArgumentException | DateTimeParseException invalid) {
      return false;
    }
  }

  /**
   * The generated enums convert through {@code fromValue} (their wire values are lowercase), and
   * throw {@code IllegalArgumentException} for anything else; a plain enum through {@code valueOf}.
   */
  private static boolean enumConstant(Class<?> type, String value) {
    try {
      Method fromValue = type.getMethod("fromValue", String.class);
      return fromValue.invoke(null, value) != null;
    } catch (NoSuchMethodException plain) {
      for (Object constant : type.getEnumConstants()) {
        if (((Enum<?>) constant).name().equals(value)) {
          return true;
        }
      }
      return false;
    } catch (ReflectiveOperationException rejected) {
      return false;
    }
  }

  /** The requested HTTP binding name on any declaration of the matched method. */
  /**
   * The message bean validation gives an empty value of a parameter with these constraints, or null
   * when they accept it. Quarkus binds an empty query parameter ({@code ?cursor=}) as null, so its
   * bean validation never sees the empty value that Jersey and Micronaut refuse (paging-v1's cursor
   * is {@code @Size(min = 1, max = 1024)}): measured on Quarkus 3.40.1.1, {@code ?cursor=} reached
   * the resource as null and answered the first page. This filter reads the raw query, so every
   * framework refuses the empty value alike, with Hibernate Validator's own wording.
   */
  static Violation emptyValueRefusal(String name, Annotation[] constraints) {
    for (Annotation constraint : constraints) {
      if (constraint instanceof Size size && size.min() > 0) {
        return RequestProblems.violation(
            name,
            PlatformViolationCode.SIZE_OUT_OF_RANGE,
            "size must be between " + size.min() + " and " + size.max(),
            "");
      }
      if (constraint instanceof Pattern pattern
          && !java.util.regex.Pattern.compile(pattern.regexp()).matcher("").matches()) {
        return RequestProblems.violation(
            name,
            PlatformViolationCode.PATTERN_MISMATCH,
            "must match \"" + pattern.regexp() + "\"",
            "");
      }
    }
    return null;
  }

  /**
   * The annotations on the declaration of parameter {@code index} that names it a query parameter.
   */
  private static Annotation[] parameterAnnotations(
      Class<?> resourceClass, Method method, int index) {
    for (Class<?> type = resourceClass; type != null && type != Object.class; ) {
      Annotation[] found = queryParameterAnnotations(type, method, index);
      if (found != null) {
        return found;
      }
      for (Class<?> contract : type.getInterfaces()) {
        found = queryParameterAnnotations(contract, method, index);
        if (found != null) {
          return found;
        }
      }
      type = type.getSuperclass();
    }
    return new Annotation[0];
  }

  private static Annotation[] queryParameterAnnotations(Class<?> type, Method method, int index) {
    try {
      Annotation[] annotations =
          type.getDeclaredMethod(method.getName(), method.getParameterTypes())
              .getParameterAnnotations()[index];
      for (Annotation annotation : annotations) {
        if (annotation instanceof QueryParam) {
          return annotations;
        }
      }
    } catch (NoSuchMethodException absent) {
      // not declared at this level
    }
    return null;
  }

  private static String parameterName(
      Class<?> resourceClass, Method method, int index, Class<? extends Annotation> source) {
    for (Class<?> type = resourceClass; type != null && type != Object.class; ) {
      String name = declaredName(type, method, index, source);
      if (name != null) {
        return name;
      }
      for (Class<?> contract : type.getInterfaces()) {
        name = declaredName(contract, method, index, source);
        if (name != null) {
          return name;
        }
      }
      type = type.getSuperclass();
    }
    return null;
  }

  private static String declaredName(
      Class<?> type, Method method, int index, Class<? extends Annotation> source) {
    try {
      Method declared = type.getDeclaredMethod(method.getName(), method.getParameterTypes());
      for (Annotation annotation : declared.getParameterAnnotations()[index]) {
        if (source == QueryParam.class && annotation instanceof QueryParam query) {
          return query.value();
        }
        if (source == HeaderParam.class && annotation instanceof HeaderParam header) {
          return header.value();
        }
      }
    } catch (NoSuchMethodException absent) {
      // not declared at this level
    }
    return null;
  }
}
