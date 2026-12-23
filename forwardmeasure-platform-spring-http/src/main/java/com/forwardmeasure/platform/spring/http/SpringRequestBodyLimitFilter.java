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
package com.forwardmeasure.platform.spring.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.openworkflow.common.model.Problem;
import com.forwardmeasure.platform.api.JsonTrees;
import com.forwardmeasure.platform.server.jaxrs.ProblemLog;
import com.forwardmeasure.platform.server.jaxrs.RequestBodyLimit;
import com.forwardmeasure.platform.server.jaxrs.RequestProblems;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Spring's edge of {@link RequestBodyLimit}. The servlet container has no body limit of its own
 * (Tomcat's limits apply to form parameters and to what it discards after an answer), so the
 * platform's limit is enforced here, as Quarkus and Micronaut enforce theirs: a declared length
 * past the limit is answered at once with the typed 413 problem; a body sent without a length is
 * read through a stream that raises {@link RequestBodyLimit.BodyTooLargeException} once it passes
 * the limit, which the JAX-RS problem mapper answers with the same problem. A service whose
 * deployment declares it streams its request bodies ({@link RequestBodyLimit#STREAMS_DECLARATION})
 * has no limit, and the filter hands every request on as it came.
 */
public class SpringRequestBodyLimitFilter implements Filter {
  private static final Logger LOG = LoggerFactory.getLogger(SpringRequestBodyLimitFilter.class);

  private final long limit;
  private final ObjectMapper mapper;

  public SpringRequestBodyLimitFilter() {
    this(RequestBodyLimit.fromEnvironment(), JsonTrees.mapper());
  }

  SpringRequestBodyLimitFilter(long limit, ObjectMapper mapper) {
    this.limit = limit;
    this.mapper = mapper;
  }

  /** The limit this filter enforces, in bytes. */
  public long limit() {
    return limit;
  }

  @Override
  public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    // A service that streams its request bodies has no limit: nothing to count or refuse.
    if (limit == RequestBodyLimit.UNLIMITED
        || !(request instanceof HttpServletRequest http)
        || !(response instanceof HttpServletResponse answer)) {
      chain.doFilter(request, response);
      return;
    }
    String declared = http.getHeader("Content-Length");
    if (RequestBodyLimit.declaresMoreThan(declared, limit)) {
      refuse(http, answer, declared);
      return;
    }
    chain.doFilter(declared == null ? new Counted(http, limit) : http, response);
  }

  private void refuse(HttpServletRequest request, HttpServletResponse response, String declared)
      throws IOException {
    String correlation = request.getHeader(ProblemLog.CORRELATION_HEADER);
    Problem problem =
        RequestProblems.withCorrelation(RequestBodyLimit.problem(limit, declared), correlation);
    ProblemLog.answered(
        LOG, request.getMethod() + " " + request.getRequestURI(), correlation, problem, null);
    response.setStatus(413);
    response.setContentType("application/problem+json");
    response.setHeader("Connection", "close");
    if (problem.getCorrelationId() != null) {
      response.setHeader("X-Correlation-ID", problem.getCorrelationId().toString());
    }
    mapper.writeValue(response.getOutputStream(), problem);
  }

  /** A request without a declared length, whose body may not pass the limit. */
  private static final class Counted extends HttpServletRequestWrapper {
    private final long limit;
    private ServletInputStream stream;

    Counted(HttpServletRequest request, long limit) {
      super(request);
      this.limit = limit;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
      if (stream == null) stream = new CountedStream(super.getInputStream(), limit);
      return stream;
    }

    @Override
    public BufferedReader getReader() throws IOException {
      String encoding = getCharacterEncoding();
      Charset charset = encoding == null ? StandardCharsets.ISO_8859_1 : Charset.forName(encoding);
      return new BufferedReader(new InputStreamReader(getInputStream(), charset));
    }
  }

  private static final class CountedStream extends ServletInputStream {
    private final ServletInputStream delegate;
    private final long limit;
    private long read;

    CountedStream(ServletInputStream delegate, long limit) {
      this.delegate = delegate;
      this.limit = limit;
    }

    private void counted(long bytes) throws RequestBodyLimit.BodyTooLargeException {
      if (bytes <= 0) return;
      read += bytes;
      if (read > limit) throw new RequestBodyLimit.BodyTooLargeException(limit);
    }

    @Override
    public int read() throws IOException {
      int value = delegate.read();
      if (value >= 0) counted(1);
      return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int count = delegate.read(buffer, offset, length);
      counted(count);
      return count;
    }

    @Override
    public boolean isFinished() {
      return delegate.isFinished();
    }

    @Override
    public boolean isReady() {
      return delegate.isReady();
    }

    @Override
    public void setReadListener(ReadListener listener) {
      delegate.setReadListener(listener);
    }
  }
}
