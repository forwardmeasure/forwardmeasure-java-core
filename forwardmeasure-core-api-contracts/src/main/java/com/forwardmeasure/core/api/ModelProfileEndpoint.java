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
package com.forwardmeasure.core.api;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The one definition of "the model endpoint of profile {@code <name>}": the logical address a
 * workflow's model call is made on, whatever the profile, and how the call names its profile.
 *
 * <p>A model call is an operation of one of the platform's model profile contracts ({@code
 * model-profile-<wire format>.openapi.yaml}, which {@code ModelProfileContract} builds from the
 * wire format's own contract). Each declares {@link #ORIGIN} as its server and the required query
 * parameter {@link #PROFILE_PARAMETER}, so the address of a call to profile {@code p} is {@code
 * https://model-profiles.forwardmeasure.internal/<the wire format's path>?model_profile=p}. Nothing
 * is served there: OpenWorkflow's operation adapter takes the profile from the address, resolves it
 * for the run's tenant in the cluster's model profile catalogue, and sends the request to the
 * profile's own URL with the profile's API key, or refuses it. A caller holds only the profile's
 * name; the contracts and the adapter both take the form from here.
 */
public final class ModelProfileEndpoint {
  /** The host of every model profile's logical endpoint. */
  public static final String HOST = "model-profiles.forwardmeasure.internal";

  /** The origin every model profile contract declares as its server. */
  public static final String ORIGIN = "https://" + HOST;

  /** The query parameter of a model profile contract's operation that names the profile. */
  public static final String PROFILE_PARAMETER = "model_profile";

  /** Optional fingerprint of the catalogue profile the call was prepared against. */
  public static final String PROFILE_DIGEST_PARAMETER = "model_profile_sha256";

  /** Wire format of a profile fingerprint. */
  public static final String PROFILE_DIGEST_PATTERN = "^[a-f0-9]{64}$";

  /** Path prefix on the internal tenant model gateway. */
  public static final String GATEWAY_PATH = "/v1/model-profiles/";

  /** Path prefix served only by a sandbox model gateway. */
  public static final String SANDBOX_GATEWAY_PATH = "/v1/sandbox-model-profiles/";

  /** Prefix of per-profile credentials used by sandbox operations. */
  public static final String SANDBOX_CREDENTIAL_PREFIX = "sandbox-";

  /** Header carrying the admitted fingerprint on the tenant model gateway request. */
  public static final String GATEWAY_DIGEST_HEADER = "X-Model-Profile-Sha256";

  /** A profile's name as the address carries it, and as the contracts' parameter schema states. */
  public static final String PROFILE_NAME_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._-]*$";

  private static final Pattern PROFILE_NAME = Pattern.compile(PROFILE_NAME_PATTERN);
  private static final Pattern PROFILE_DIGEST = Pattern.compile(PROFILE_DIGEST_PATTERN);

  private ModelProfileEndpoint() {}

  /**
   * Whether {@code address} is on the model profiles' logical origin, whatever profile it names.
   */
  public static boolean isModelProfileEndpoint(URI address) {
    return address != null
        && "https".equalsIgnoreCase(address.getScheme())
        && address.getHost() != null
        && HOST.equals(address.getHost().toLowerCase(Locale.ROOT))
        && address.getPort() < 0
        && address.getRawUserInfo() == null;
  }

  /**
   * The name of the profile {@code address} names.
   *
   * @throws IllegalArgumentException when {@code address} is not a model profile endpoint, or names
   *     no profile, more than one, or one that is not a profile name
   */
  public static String profileNamed(URI address) {
    String named = parameter(address, PROFILE_PARAMETER);
    if (named == null)
      throw new IllegalArgumentException(
          "A model profile's endpoint names its profile in the query parameter "
              + PROFILE_PARAMETER
              + ", which the call does not give");
    if (!PROFILE_NAME.matcher(named).matches())
      throw new IllegalArgumentException(
          "A model profile's name is letters, digits, '.', '_' and '-', starting with a letter or"
              + " digit; the call's "
              + PROFILE_PARAMETER
              + " is not one");
    return named;
  }

  /** The profile fingerprint required by the call, or null when the call leaves it unpinned. */
  public static String requiredDigest(URI address) {
    String digest = parameter(address, PROFILE_DIGEST_PARAMETER);
    if (digest != null && !PROFILE_DIGEST.matcher(digest).matches()) {
      throw new IllegalArgumentException(PROFILE_DIGEST_PARAMETER + " is not a SHA-256 digest");
    }
    return digest;
  }

  private static String parameter(URI address, String parameter) {
    Objects.requireNonNull(address, "address");
    if (!isModelProfileEndpoint(address))
      throw new IllegalArgumentException(address + " is not a model profile's endpoint");
    String value = null;
    String query = address.getRawQuery();
    if (query != null) {
      for (String pair : query.split("&", -1)) {
        int equals = pair.indexOf('=');
        String name =
            URLDecoder.decode(
                equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
        if (!parameter.equals(name)) continue;
        if (value != null)
          throw new IllegalArgumentException(
              "A model profile's endpoint gives " + parameter + " more than once");
        value =
            equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
      }
    }
    return value;
  }
}
