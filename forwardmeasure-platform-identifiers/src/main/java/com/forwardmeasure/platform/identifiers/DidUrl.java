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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A W3C DID Core 1.1 DID URL made of a DID, an absolute path, an optional query, and an optional
 * fragment ({@code
 * did:fwm:bundle:fei/resolution-application.contract.json?version=3#/$defs/output}): the path names
 * a resource the DID's subject holds, the query carries parameters of the platform's DID method,
 * and the fragment points into the resource.
 *
 * <p>The one query parameter the platform's method defines is {@value #VERSION_PARAMETER}: the
 * registry version of a bundle resource, which the workflow publisher writes into every reference
 * it renders so a definition reads exactly the content it was published against. DID Core's own
 * {@code versionId} names a version of the DID document, not of a resource, so it is not used.
 *
 * <p>{@link java.net.URI} treats a DID URL as opaque, so {@code URI.resolve} silently ignores
 * relative references against it; {@link #resolve(String)} applies RFC 3986 reference resolution to
 * the path, query, and fragment instead.
 *
 * @param did the DID
 * @param path the absolute, normalized path
 * @param query the query without its {@code ?}, or {@code null} when there is none
 * @param fragment the fragment without its {@code #}, or {@code null} when there is none
 */
public record DidUrl(Did did, String path, String query, String fragment) {
  /** The query parameter naming the registry version of a bundle resource. */
  public static final String VERSION_PARAMETER = "version";

  private static final Pattern PATH =
      Pattern.compile("^(/(?:[A-Za-z0-9._~!$&'()*+,;=:@-]|%[0-9A-Fa-f]{2})*)+$");
  // RFC 3986: query = fragment = *( pchar / "/" / "?" ).
  private static final Pattern QUERY_OR_FRAGMENT =
      Pattern.compile("^(?:[A-Za-z0-9._~!$&'()*+,;=:@/?-]|%[0-9A-Fa-f]{2})+$");
  private static final Pattern VERSION = Pattern.compile("^[A-Za-z0-9._-]+$");

  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public static DidUrl parse(String value) {
    Objects.requireNonNull(value, "value");
    int slash = value.indexOf('/');
    int query = value.indexOf('?');
    int hash = value.indexOf('#');
    if (slash < 0 || (query >= 0 && query < slash) || (hash >= 0 && hash < slash)) {
      throw new IllegalArgumentException("A DID URL must carry a path: " + value);
    }
    String fragment = hash < 0 ? null : value.substring(hash + 1);
    String beforeFragment = hash < 0 ? value : value.substring(0, hash);
    int queryStart = beforeFragment.indexOf('?');
    String queryPart = queryStart < 0 ? null : beforeFragment.substring(queryStart + 1);
    String path =
        queryStart < 0
            ? beforeFragment.substring(slash)
            : beforeFragment.substring(slash, queryStart);
    return new DidUrl(Did.parse(value.substring(0, slash)), path, queryPart, fragment);
  }

  /** A DID URL with a path only. */
  public DidUrl(Did did, String path) {
    this(did, path, null, null);
  }

  public DidUrl {
    Objects.requireNonNull(did, "did");
    Objects.requireNonNull(path, "path");
    if (!PATH.matcher(path).matches() || path.contains("?") || path.contains("#")) {
      throw new IllegalArgumentException("Not a DID URL path: " + path);
    }
    for (String segment : path.substring(1).split("/", -1)) {
      if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
        throw new IllegalArgumentException("DID URL path must be normalized: " + path);
      }
    }
    if (query != null && !QUERY_OR_FRAGMENT.matcher(query).matches()) {
      throw new IllegalArgumentException("Not a DID URL query: " + query);
    }
    if (fragment != null
        && (fragment.contains("#") || !QUERY_OR_FRAGMENT.matcher(fragment).matches())) {
      throw new IllegalArgumentException("Not a DID URL fragment: " + fragment);
    }
    if (query != null) {
      List<String> versions = parameterValues(query, VERSION_PARAMETER);
      if (versions.size() > 1) {
        throw new IllegalArgumentException(
            "A DID URL names at most one " + VERSION_PARAMETER + ": ?" + query);
      }
      if (versions.size() == 1 && !VERSION.matcher(versions.get(0)).matches()) {
        throw new IllegalArgumentException(
            "Not a registry version in a DID URL: " + VERSION_PARAMETER + "=" + versions.get(0));
      }
    }
  }

  /** True for text that starts with {@code did:} - the cheap test before {@link #parse}. */
  public static boolean isDidUrl(String value) {
    return value != null && value.startsWith("did:");
  }

  /** The value of the query parameter {@code name}, when the query carries it exactly once. */
  public Optional<String> queryParameter(String name) {
    Objects.requireNonNull(name, "name");
    if (query == null) {
      return Optional.empty();
    }
    List<String> values = parameterValues(query, name);
    if (values.size() > 1) {
      throw new IllegalArgumentException(
          "DID URL " + this + " carries the query parameter " + name + " more than once");
    }
    return values.stream().findFirst();
  }

  /** The registry version this DID URL pins ({@value #VERSION_PARAMETER}), when it pins one. */
  public Optional<String> version() {
    return queryParameter(VERSION_PARAMETER);
  }

  /**
   * This DID URL pinned to registry version {@code version}: any version it already names is
   * replaced, every other query parameter and the fragment are kept.
   */
  public DidUrl withVersion(String version) {
    Objects.requireNonNull(version, "version");
    List<String> kept = otherParameters(VERSION_PARAMETER);
    kept.add(VERSION_PARAMETER + "=" + version);
    return new DidUrl(did, path, String.join("&", kept), fragment);
  }

  /** This DID URL without its {@value #VERSION_PARAMETER}, keeping the rest of it. */
  public DidUrl withoutVersion() {
    List<String> kept = otherParameters(VERSION_PARAMETER);
    return new DidUrl(did, path, kept.isEmpty() ? null : String.join("&", kept), fragment);
  }

  /** This DID URL with {@code fragment} ({@code null} for none). */
  public DidUrl withFragment(String fragment) {
    return new DidUrl(did, path, query, fragment);
  }

  /** The resource this DID URL names: the same DID URL without its fragment. */
  public DidUrl resource() {
    return fragment == null ? this : new DidUrl(did, path, query, null);
  }

  /**
   * Resolves a reference found inside the resource this DID URL names, as RFC 3986 (section 5.2)
   * does for a hierarchical URI: an absolute DID URL is returned as is; a reference with only a
   * query and/or fragment keeps this path (and this query, when it names none); a path starting
   * with {@code /} replaces this path; any other path replaces this path's last segment. A
   * reference with a path never inherits this query, so a relative reference out of a pinned
   * document names its target unpinned. Dot segments are removed; climbing above the root is
   * rejected rather than clamped.
   */
  public DidUrl resolve(String reference) {
    Objects.requireNonNull(reference, "reference");
    if (isDidUrl(reference)) {
      return parse(reference);
    }
    if (reference.contains(":") && reference.indexOf(':') < firstOf(reference, '/', '?', '#')) {
      throw new IllegalArgumentException(
          "A reference inside a DID-addressed resource must be relative or a DID URL: "
              + reference);
    }
    int hash = reference.indexOf('#');
    String referenceFragment = hash < 0 ? null : reference.substring(hash + 1);
    String beforeFragment = hash < 0 ? reference : reference.substring(0, hash);
    int queryStart = beforeFragment.indexOf('?');
    String referenceQuery = queryStart < 0 ? null : beforeFragment.substring(queryStart + 1);
    String referencePath =
        queryStart < 0 ? beforeFragment : beforeFragment.substring(0, queryStart);
    if (referencePath.isEmpty()) {
      return new DidUrl(
          did, path, referenceQuery != null ? referenceQuery : query, referenceFragment);
    }
    String merged =
        referencePath.startsWith("/")
            ? referencePath
            : path.substring(0, path.lastIndexOf('/') + 1) + referencePath;
    Deque<String> segments = new ArrayDeque<>();
    for (String segment : merged.substring(1).split("/", -1)) {
      if (".".equals(segment) || segment.isEmpty()) {
        continue;
      }
      if ("..".equals(segment)) {
        if (segments.isEmpty()) {
          throw new IllegalArgumentException("Reference climbs above " + did + ": " + reference);
        }
        segments.removeLast();
      } else {
        segments.addLast(segment);
      }
    }
    if (segments.isEmpty()) {
      throw new IllegalArgumentException("Reference resolves to no resource: " + reference);
    }
    return new DidUrl(did, "/" + String.join("/", segments), referenceQuery, referenceFragment);
  }

  private List<String> otherParameters(String name) {
    List<String> kept = new ArrayList<>();
    if (query != null) {
      for (String parameter : query.split("&", -1)) {
        if (!parameter.isEmpty() && !name.equals(parameterName(parameter))) {
          kept.add(parameter);
        }
      }
    }
    return kept;
  }

  private static List<String> parameterValues(String query, String name) {
    List<String> values = new ArrayList<>();
    for (String parameter : query.split("&", -1)) {
      if (name.equals(parameterName(parameter))) {
        int equals = parameter.indexOf('=');
        values.add(equals < 0 ? "" : parameter.substring(equals + 1));
      }
    }
    return values;
  }

  private static String parameterName(String parameter) {
    int equals = parameter.indexOf('=');
    return equals < 0 ? parameter : parameter.substring(0, equals);
  }

  private static int firstOf(String value, char... characters) {
    int first = Integer.MAX_VALUE;
    for (char character : characters) {
      int index = value.indexOf(character);
      if (index >= 0 && index < first) {
        first = index;
      }
    }
    return first;
  }

  @JsonValue
  @Override
  public String toString() {
    return did.value()
        + path
        + (query == null ? "" : "?" + query)
        + (fragment == null ? "" : "#" + fragment);
  }
}
