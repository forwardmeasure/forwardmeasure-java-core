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

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The platform's own DID method and the DIDs it mints. The method name is configuration (shared
 * platform value {@code platform.identity.didMethod}, delivered as {@value #METHOD_ENV}), never a
 * literal in code, so it can be renamed in one place.
 *
 * <ul>
 *   <li>{@code did:<method>:bundle:<workflow namespace>} - a product's workflow bundle; its
 *       resources are addressed as DID URLs ({@link DidUrl}) under it.
 *   <li>{@code did:<method>:entity:<tenantId>:<subjectUuid>} - a resolved entity.
 * </ul>
 *
 * <p>Workflow definitions are data, so they can't read configuration: they write {@value
 * #BUNDLE_DID_TOKEN} where their own bundle's DID belongs ({@code @BUNDLE_DID@/asyncapi.yaml}), and
 * the bundle install renders it with {@link #renderBundleDid}. Neither the method nor the workflow
 * namespace is ever written in a definition.
 *
 * <p>A definition names another bundle's resource with {@code @BUNDLE_DID:<alias>@}
 * ({@code @BUNDLE_DID:selfsame@/selfsame.openapi.yaml}), where the alias is one the caller's bundle
 * release declares. {@link #renderBundleReferences} renders both token forms from an alias map,
 * pins every referenced resource to a registry version ({@code ?version=}), keeps any fragment, and
 * refuses an alias the map does not declare ({@link BundleAliasRefused}).
 */
public record PlatformDids(String method) {
  public static final String METHOD_ENV = "FORWARDMEASURE_DID_METHOD";
  public static final String BUNDLE_DID_TOKEN = "@BUNDLE_DID@";

  /** How a reference to another bundle starts: {@code @BUNDLE_DID:<alias>@}. */
  public static final String BUNDLE_ALIAS_TOKEN_PREFIX = "@BUNDLE_DID:";

  private static final Pattern ALIAS = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");
  // Either token, then (optionally) a resource path, query, and fragment. A path is made of the
  // characters a bundle file name may hold; a fragment of the characters a JSON Pointer is written
  // with. Quotes, commas, brackets, and whitespace end a reference, whatever YAML style holds it.
  private static final Pattern BUNDLE_REFERENCE =
      Pattern.compile(
          "@BUNDLE_DID(?::([^@\\s]*))?@"
              + "((?:/(?:[A-Za-z0-9._~-]|%[0-9A-Fa-f]{2})+)+)?"
              + "(\\?(?:[A-Za-z0-9._~!$&*+;=:@/?-]|%[0-9A-Fa-f]{2})*)?"
              + "(#(?:[A-Za-z0-9._~!$&*+;=:@/?-]|%[0-9A-Fa-f]{2})*)?");
  private static final Pattern METHOD = Pattern.compile("^[a-z0-9]+$");
  private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9._-]+$");
  private static final String BUNDLE = "bundle";
  private static final String ENTITY = "entity";

  public PlatformDids {
    Objects.requireNonNull(method, "method");
    if (!METHOD.matcher(method).matches()) {
      throw new IllegalArgumentException("Not a DID method name: " + method);
    }
  }

  /**
   * The method from {@value #METHOD_ENV}; fails when it is unset, never falls back to a default.
   */
  public static PlatformDids fromEnvironment() {
    String configured = System.getenv(METHOD_ENV);
    if (configured == null || configured.isBlank()) {
      throw new IllegalStateException(METHOD_ENV + " is not set");
    }
    return new PlatformDids(configured.trim());
  }

  public Did bundle(String workflowNamespace) {
    return Did.parse(
        "did:" + method + ":" + BUNDLE + ":" + segment(workflowNamespace, "workflow namespace"));
  }

  public DidUrl bundleResource(String workflowNamespace, String path) {
    return new DidUrl(bundle(workflowNamespace), path);
  }

  public Did entity(UUID tenantId, UUID subjectUuid) {
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(subjectUuid, "subjectUuid");
    return Did.parse("did:" + method + ":" + ENTITY + ":" + tenantId + ":" + subjectUuid);
  }

  /**
   * The subject UUID when {@code did} is this platform's canonical entity DID for {@code tenantId}
   * - the inverse of {@link #entity(UUID, UUID)}. Empty for any other DID: another method, another
   * tenant, a bundle DID, or a non-canonical spelling. A canonical entity DID names its subject by
   * construction, so resolving one never depends on a DID document having been minted.
   */
  public Optional<UUID> entitySubject(UUID tenantId, Did did) {
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(did, "did");
    String prefix = ENTITY + ":" + tenantId + ":";
    String id = did.methodSpecificId();
    if (!method.equals(did.method()) || !id.startsWith(prefix)) {
      return Optional.empty();
    }
    String subject = id.substring(prefix.length());
    try {
      UUID parsed = UUID.fromString(subject);
      return parsed.toString().equals(subject) ? Optional.of(parsed) : Optional.empty();
    } catch (IllegalArgumentException notUuid) {
      return Optional.empty();
    }
  }

  /**
   * {@code text} with every {@value #BUNDLE_DID_TOKEN} replaced by the bundle DID of {@code
   * workflowNamespace}.
   */
  public String renderBundleDid(String text, String workflowNamespace) {
    Objects.requireNonNull(text, "text");
    return text.replace(BUNDLE_DID_TOKEN, bundle(workflowNamespace).value());
  }

  /**
   * The aliases {@code text} names with {@code @BUNDLE_DID:<alias>@}, sorted. A token with a
   * malformed alias is refused, so a check of the aliases against an alias map never misses one.
   */
  public static Set<String> bundleAliases(String text) {
    Objects.requireNonNull(text, "text");
    Set<String> aliases = new TreeSet<>();
    Matcher reference = BUNDLE_REFERENCE.matcher(text);
    while (reference.find()) {
      if (reference.group(1) != null) {
        aliases.add(alias(reference.group(1)));
      }
    }
    return aliases;
  }

  /**
   * {@code text} with every {@value #BUNDLE_DID_TOKEN} rendered as {@code ownBundle} and every
   * {@code @BUNDLE_DID:<alias>@} as the bundle DID {@code bundles} maps the alias to. Paths and
   * fragments after a token are kept as written; nothing is pinned.
   *
   * @throws BundleAliasRefused when {@code text} names an alias {@code bundles} does not declare,
   *     or a malformed token; the exception names every one of them
   */
  public static String renderBundleDids(String text, Did ownBundle, Map<String, Did> bundles) {
    return render(text, ownBundle, bundles, null);
  }

  /**
   * {@code text} with every bundle reference rendered and pinned: each {@value #BUNDLE_DID_TOKEN}
   * or {@code @BUNDLE_DID:<alias>@} followed by a resource path becomes a DID URL with {@code
   * ?version=} set to what {@code versionOf} answers for that resource (the DID URL without query
   * or fragment), and its fragment kept, so {@code @BUNDLE_DID:selfsame@/selfsame.openapi.yaml}
   * renders as {@code did:fwm:bundle:selfsame/selfsame.openapi.yaml?version=7}. A token without a
   * path renders as the bare DID.
   *
   * @throws BundleAliasRefused when {@code text} names an alias {@code bundles} does not declare, a
   *     malformed token, or a reference that already carries a query (the publisher pins every
   *     reference; a source never does)
   */
  public static String renderBundleReferences(
      String text, Did ownBundle, Map<String, Did> bundles, Function<DidUrl, String> versionOf) {
    return render(text, ownBundle, bundles, Objects.requireNonNull(versionOf, "versionOf"));
  }

  private static String render(
      String text, Did ownBundle, Map<String, Did> bundles, Function<DidUrl, String> versionOf) {
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(ownBundle, "ownBundle");
    Objects.requireNonNull(bundles, "bundles");
    Set<String> refused = new TreeSet<>();
    StringBuilder rendered = new StringBuilder(text.length());
    Matcher reference = BUNDLE_REFERENCE.matcher(text);
    int end = 0;
    while (reference.find()) {
      rendered.append(text, end, reference.start());
      end = reference.end();
      String alias = reference.group(1);
      Did bundle;
      if (alias == null) {
        bundle = ownBundle;
      } else if (!ALIAS.matcher(alias).matches()) {
        refused.add("malformed bundle alias token " + reference.group());
        continue;
      } else {
        bundle = bundles.get(alias);
        if (bundle == null) {
          refused.add("undeclared bundle alias '" + alias + "'");
          continue;
        }
      }
      String path = reference.group(2);
      String query = reference.group(3);
      String fragment = reference.group(4);
      if (versionOf != null && query != null) {
        refused.add("a bundle reference already carries a query: " + reference.group());
        continue;
      }
      if (path == null || versionOf == null) {
        rendered.append(bundle.value());
        rendered.append(path == null ? "" : path);
        rendered.append(query == null ? "" : query);
        rendered.append(fragment == null ? "" : fragment);
        continue;
      }
      DidUrl resource = new DidUrl(bundle, path);
      String version = versionOf.apply(resource);
      if (version == null) {
        refused.add("no registry version for " + resource);
        continue;
      }
      DidUrl pinned = resource.withVersion(version);
      rendered.append(
          fragment == null || fragment.length() == 1
              ? pinned.toString() + (fragment == null ? "" : fragment)
              : pinned.withFragment(fragment.substring(1)).toString());
    }
    rendered.append(text, end, text.length());
    String result = rendered.toString();
    if (result.contains(BUNDLE_DID_TOKEN) || result.contains(BUNDLE_ALIAS_TOKEN_PREFIX)) {
      refused.add("a bundle DID token is left unrendered");
    }
    if (!refused.isEmpty()) {
      throw new BundleAliasRefused(refused);
    }
    return result;
  }

  private static String alias(String alias) {
    if (!ALIAS.matcher(alias).matches()) {
      throw new BundleAliasRefused(Set.of("malformed bundle alias '" + alias + "'"));
    }
    return alias;
  }

  /** The bundle's workflow namespace when {@code did} is one of this platform's bundle DIDs. */
  public Optional<String> workflowNamespace(Did did) {
    Objects.requireNonNull(did, "did");
    String prefix = BUNDLE + ":";
    String id = did.methodSpecificId();
    if (!method.equals(did.method()) || !id.startsWith(prefix)) {
      return Optional.empty();
    }
    String namespace = id.substring(prefix.length());
    return SEGMENT.matcher(namespace).matches() ? Optional.of(namespace) : Optional.empty();
  }

  private static String segment(String value, String name) {
    Objects.requireNonNull(value, name);
    if (!SEGMENT.matcher(value).matches()) {
      throw new IllegalArgumentException("Not a valid " + name + " for a DID: " + value);
    }
    return value;
  }
}
