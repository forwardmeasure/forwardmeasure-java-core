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

import com.forwardmeasure.openworkflow.common.model.PlatformProblemType;
import com.forwardmeasure.openworkflow.common.model.PlatformViolationCode;
import com.forwardmeasure.openworkflow.common.model.Problem;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * The one request-body limit of every service, on every framework: a request whose body is larger
 * than {@value #SETTING} bytes (default {@value #DEFAULT_BYTES}) is refused with a 413 problem of
 * type {@code urn:forwardmeasure:platform:payload-too-large} whose single violation, on {@code
 * body} with code {@code size_out_of_range}, names the setting and the limit.
 *
 * <p>An interim bound: services still hold a body in one in-memory value, and the JVM's largest
 * array is just under 2 GiB, so the default is the largest body a service can hold. Bodies are to
 * stream to object storage instead (limits sweep, section 9 item 9); each service's limit goes as
 * it does. Quarkus and Micronaut are given this limit as their own body limit, so the framework
 * refuses a body it is reading past it; Spring's servlet container has no body limit of its own, so
 * the platform's filter enforces it there.
 *
 * <p>A service that streams its request bodies (reads every body that grows with its data from the
 * request stream and stages content to object storage) declares so in its deployment's code: the
 * resource {@value #STREAMS_DECLARATION} on its classpath, packaged with the deployment module, so
 * no operator setting can turn it on or off. For such a service every framework body limit is
 * unlimited ({@link #UNLIMITED}), and a configured {@value #SETTING} stops it at start: the limit
 * is for services that still hold bodies whole.
 */
public final class RequestBodyLimit {
  /** The environment variable that sets the limit, in bytes; a positive whole number. */
  public static final String SETTING = "FORWARDMEASURE_HTTP_MAX_REQUEST_BODY_BYTES";

  /** The limit when {@link #SETTING} is not set: 2,147,483,647 bytes. */
  public static final long DEFAULT_BYTES = Integer.MAX_VALUE;

  /**
   * The per-service settings this one replaced. Naming one is refused at start, so a deployment
   * that still sets one learns that it no longer does anything.
   */
  public static final List<String> RETIRED_SETTINGS =
      List.of(
          "NEXOGRAPH_MAX_REQUEST_SIZE",
          "SELFSAME_MAX_REQUEST_SIZE",
          "INDEXICAL_MAX_UPLOAD_SIZE",
          "AGENT_ENSEMBLE_STUDIO_MAX_UPLOAD_SIZE",
          "AGENT_ENSEMBLE_STUDIO_MAX_UPLOAD_BYTES");

  /**
   * The resource a deployment module carries to declare that its service streams its request
   * bodies; its content is a line saying why, for a reader.
   */
  public static final String STREAMS_DECLARATION = "META-INF/forwardmeasure/streams-request-bodies";

  /** The limit of a service that streams its request bodies: none. */
  public static final long UNLIMITED = Long.MAX_VALUE;

  private RequestBodyLimit() {}

  /**
   * The limit this process's environment sets ({@link #configured}), {@link #UNLIMITED} for a
   * service whose deployment declares it streams its request bodies.
   */
  public static long fromEnvironment() {
    return configured(System::getenv, streamsBodies(loader()));
  }

  /** Whether the deployment on {@code loader}'s classpath declares it streams its bodies. */
  public static boolean streamsBodies(ClassLoader loader) {
    Objects.requireNonNull(loader, "loader");
    return loader.getResource(STREAMS_DECLARATION) != null;
  }

  /** The classpath a deployment's declaration is on: the thread's, else this class's. */
  public static ClassLoader loader() {
    ClassLoader context = Thread.currentThread().getContextClassLoader();
    return context != null ? context : RequestBodyLimit.class.getClassLoader();
  }

  /**
   * {@link #configured(UnaryOperator)} for a service that streams its request bodies when {@code
   * streams}: {@link #UNLIMITED}, and {@value #SETTING} is refused.
   *
   * @throws IllegalStateException as {@link #configured(UnaryOperator)}, and when a service that
   *     streams its bodies is given {@value #SETTING}
   */
  public static long configured(UnaryOperator<String> environment, boolean streams) {
    if (!streams) return configured(environment);
    Objects.requireNonNull(environment, "environment");
    refuseRetired(environment);
    if (environment.apply(SETTING) != null) {
      throw new IllegalStateException(
          SETTING
              + " is set, but this service streams its request bodies ("
              + STREAMS_DECLARATION
              + ") and has no request-body limit. Remove "
              + SETTING
              + " from its deployment.");
    }
    return UNLIMITED;
  }

  /**
   * The limit {@code environment} sets: {@link #SETTING}, or {@link #DEFAULT_BYTES} when it is
   * unset or blank.
   *
   * @throws IllegalStateException when {@link #SETTING} is not a positive whole number, or a {@link
   *     #RETIRED_SETTINGS retired setting} is set
   */
  public static long configured(UnaryOperator<String> environment) {
    Objects.requireNonNull(environment, "environment");
    refuseRetired(environment);
    String value = environment.apply(SETTING);
    if (value == null || value.isBlank()) return DEFAULT_BYTES;
    long bytes;
    try {
      bytes = Long.parseLong(value.strip());
    } catch (NumberFormatException notANumber) {
      throw new IllegalStateException(
          SETTING + " must be a positive whole number of bytes, not '" + value + "'", notANumber);
    }
    if (bytes <= 0) {
      throw new IllegalStateException(
          SETTING + " must be a positive whole number of bytes, not " + bytes);
    }
    return bytes;
  }

  private static void refuseRetired(UnaryOperator<String> environment) {
    for (String retired : RETIRED_SETTINGS) {
      if (environment.apply(retired) != null) {
        throw new IllegalStateException(
            retired
                + " is no longer read: every service's request-body limit is "
                + SETTING
                + " (default "
                + DEFAULT_BYTES
                + " bytes). Remove "
                + retired
                + ".");
      }
    }
  }

  /**
   * Whether a request that declares {@code contentLength} (its {@code Content-Length} header, or
   * null when it sends none) declares a body larger than {@code limit}. An unreadable header is not
   * this check's to refuse.
   */
  public static boolean declaresMoreThan(String contentLength, long limit) {
    if (contentLength == null || contentLength.isBlank()) return false;
    try {
      return Long.parseLong(contentLength.strip()) > limit;
    } catch (NumberFormatException unreadable) {
      return false;
    }
  }

  /**
   * The problem for a body larger than {@code limit} bytes.
   *
   * @param declared the length the request declared, or null when it declared none (a body that
   *     kept arriving past the limit)
   */
  public static Problem problem(long limit, Long declared) {
    String message =
        "The request body is larger than "
            + limit
            + " bytes, the limit "
            + SETTING
            + " sets for this service.";
    Problem problem = RequestProblems.of(PlatformProblemType.PAYLOAD_TOO_LARGE, 413, message);
    problem.setViolations(
        List.of(
            RequestProblems.violation(
                RequestProblems.BODY,
                PlatformViolationCode.SIZE_OUT_OF_RANGE,
                message,
                declared == null ? null : declared.toString())));
    return problem;
  }

  /** {@link #problem(long, Long)} for a request that declared {@code contentLength}. */
  public static Problem problem(long limit, String contentLength) {
    Long declared = null;
    if (contentLength != null) {
      try {
        declared = Long.parseLong(contentLength.strip());
      } catch (NumberFormatException unreadable) {
        declared = null;
      }
    }
    return problem(limit, declared);
  }

  /** The {@link BodyTooLargeException} in {@code failure}'s causes, or null. */
  public static BodyTooLargeException cause(Throwable failure) {
    Throwable current = failure;
    int depth = 0;
    while (current != null && depth++ < 64) {
      if (current instanceof BodyTooLargeException tooLarge) return tooLarge;
      if (current.getCause() == current) return null;
      current = current.getCause();
    }
    return null;
  }

  /**
   * A body that kept arriving past the limit, raised by the stream it is read from (Spring's
   * filter), so the request's resource never sees part of it.
   */
  public static final class BodyTooLargeException extends java.io.IOException {
    private static final long serialVersionUID = 1L;

    private final long limit;

    public BodyTooLargeException(long limit) {
      super("The request body is larger than " + limit + " bytes (" + SETTING + ")");
      this.limit = limit;
    }

    /** The limit the body passed, in bytes. */
    public long limit() {
      return limit;
    }
  }
}
