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

import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.ws.rs.ConstrainedTo;
import jakarta.ws.rs.RuntimeType;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.ext.Provider;
import jakarta.ws.rs.ext.ReaderInterceptor;
import jakarta.ws.rs.ext.ReaderInterceptorContext;
import java.io.IOException;

/**
 * Answers a request body that nests deeper or holds a longer number than {@link JsonReadLimits}
 * allows with the typed 400 problem ({@link JsonBindingProblems#bodyProblem}), on Quarkus REST and
 * Jersey. Jackson raises that refusal with no parser attached, so the platform's Jackson mappers
 * alone could not tell it from the server's own JSON and would answer a 500; around the reading of
 * the request entity it can only be the request's. The refusal stays the cause of the answer, which
 * the platform's last-resort mapper logs. Every other failure passes unchanged. Server only.
 */
@Provider
@ConstrainedTo(RuntimeType.SERVER)
public class JsonReadLimitInterceptor implements ReaderInterceptor {
  @Override
  public Object aroundReadFrom(ReaderInterceptorContext context) throws IOException {
    try {
      return context.proceed();
    } catch (JsonProcessingException failure) {
      if (JsonReadLimits.refusal(failure) == null) throw failure;
      throw new WebApplicationException(failure, JsonBindingProblems.bodyResponse(failure));
    } catch (WebApplicationException failure) {
      // Quarkus wraps Jackson's refusal in an empty 400 before returning from its body reader.
      if (failure.getResponse().getStatus() == 400
          && !failure.getResponse().hasEntity()
          && failure.getCause() instanceof JsonProcessingException json
          && JsonReadLimits.refusal(json) != null) {
        throw new WebApplicationException(failure, JsonBindingProblems.bodyResponse(json));
      }
      throw failure;
    }
  }
}
