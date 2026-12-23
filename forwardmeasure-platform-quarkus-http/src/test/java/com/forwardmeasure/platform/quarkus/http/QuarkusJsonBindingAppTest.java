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
package com.forwardmeasure.platform.quarkus.http;

import com.forwardmeasure.platform.api.testsupport.JsonRequestBindingContract;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.net.URI;
import java.util.Map;

/** Real Quarkus REST/Jackson binding with the normal platform body budget. */
@QuarkusTest
@TestProfile(QuarkusJsonBindingAppTest.BindingProfile.class)
class QuarkusJsonBindingAppTest extends JsonRequestBindingContract {
  public static class BindingProfile implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of(
          "quarkus.http.limits.max-body-size",
          Long.toString(RequestBodyLimit.DEFAULT_BYTES),
          "quarkus.devservices.enabled",
          "false");
    }
  }

  @TestHTTPResource("/v1/bodies")
  URI bodies;

  @Override
  protected URI endpoint() {
    return bodies;
  }
}
