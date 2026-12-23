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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Where a service that runs once per tenant is, for callers shared between tenants. Configured as
 * {@code <tenant DID>=<url>,...}, or as one URL with no tenant, which serves every tenant and is
 * for single-tenant development. A tenant with no entry has no address: there's no default, so a
 * call can't reach another tenant's service.
 */
public final class TenantUpstreams {
  private static final System.Logger LOGGER = System.getLogger(TenantUpstreams.class.getName());

  private static final String TENANT_DID_ATTRIBUTE = "forwardmeasure.tenant-did";
  private static final ObjectMapper JSON = JsonTrees.mapper();

  private final String everyTenant;
  private final Map<String, String> byTenant;
  private final Map<UUID, String> byTenantId;

  private TenantUpstreams(String everyTenant, Map<String, String> byTenant) {
    this.everyTenant = everyTenant;
    this.byTenant = Map.copyOf(byTenant);
    var ids = new LinkedHashMap<UUID, String>();
    byTenant.forEach(
        (did, url) -> ids.put(UUID.nameUUIDFromBytes(did.getBytes(StandardCharsets.UTF_8)), url));
    this.byTenantId = Map.copyOf(ids);
  }

  public static TenantUpstreams parse(String configuration) {
    if (configuration == null || configuration.isBlank())
      return new TenantUpstreams(null, Map.of());
    if (!configuration.contains("=")) return new TenantUpstreams(configuration.strip(), Map.of());
    var entries = new LinkedHashMap<String, String>();
    for (String entry : configuration.split(",")) {
      int separator = entry.indexOf('=');
      if (separator < 1 || separator == entry.strip().length() - 1)
        throw new IllegalArgumentException("Tenant upstreams must be <tenant DID>=<url>,...");
      String did = entry.substring(0, separator).strip();
      if (!did.startsWith("did:"))
        throw new IllegalArgumentException("Tenant upstreams must be keyed by tenant DID");
      if (entries.put(did, entry.substring(separator + 1).strip()) != null)
        throw new IllegalArgumentException("A tenant upstream is listed twice");
    }
    return new TenantUpstreams(null, entries);
  }

  /** Whether any tenant has an address. */
  public boolean configured() {
    return everyTenant != null || !byTenant.isEmpty();
  }

  /** Whether one address serves every tenant, so no call needs to say which tenant it's for. */
  public boolean servesEveryTenant() {
    return everyTenant != null;
  }

  /** The address of {@code tenantDid}'s service, if it has one. */
  public Optional<String> forTenant(String tenantDid) {
    if (everyTenant != null) return Optional.of(everyTenant);
    return Optional.ofNullable(tenantDid == null ? null : byTenant.get(tenantDid));
  }

  /**
   * The address of the service for the tenant with this id, which every part of the platform
   * derives from the tenant's DID, for a caller that has only the id.
   */
  public Optional<String> forTenantId(UUID tenantId) {
    if (everyTenant != null) return Optional.of(everyTenant);
    return Optional.ofNullable(tenantId == null ? null : byTenantId.get(tenantId));
  }

  /** The address of the service for the tenant named in a bearer token, for routing only. */
  public Optional<String> forAuthorization(String authorization) {
    if (everyTenant != null) return Optional.of(everyTenant);
    return activeTenantDid(authorization).flatMap(this::forTenant);
  }

  /** Every address, by tenant DID; empty when one address serves every tenant. */
  public Map<String, String> byTenant() {
    return byTenant;
  }

  /** The one address that serves every tenant, when that's how this is configured. */
  public Optional<String> everyTenant() {
    return Optional.ofNullable(everyTenant);
  }

  /**
   * The DID of the active Organization in a bearer token, for routing only. The signature isn't
   * checked here: the service it reaches checks it, and refuses a token for any other tenant, so a
   * forged token reaches nothing it couldn't already call. Empty unless there's exactly one.
   */
  public static Optional<String> activeTenantDid(String authorization) {
    if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7))
      return Optional.empty();
    String[] parts = authorization.substring(7).strip().split("\\.");
    if (parts.length != 3) return Optional.empty();
    try {
      JsonNode claims =
          JSON.readTree(
              new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
      JsonNode organizations = claims.path("organization");
      if (!organizations.isObject() || organizations.size() != 1) return Optional.empty();
      JsonNode did = organizations.elements().next().path(TENANT_DID_ATTRIBUTE);
      if (did.isArray() && did.size() == 1) did = did.get(0);
      return did.isTextual() && !did.asText().isBlank()
          ? Optional.of(did.asText())
          : Optional.empty();
    } catch (Exception malformed) {
      // Never the token itself: only that it could not be read, and what happens instead.
      LOGGER.log(
          System.Logger.Level.WARNING,
          "A bearer token's claims could not be read ({0}); the request is routed with no active"
              + " tenant",
          malformed.getClass().getName());
      return Optional.empty();
    }
  }
}
