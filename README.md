# forwardmeasure-java-core

Apache-2.0 core shared Java libraries extracted from `forwardmeasure-platform` so open-source ForwardMeasure libraries (`forwardmeasure-jpa`, `forwardmeasure-testcontainers`, `forwardmeasure-database-migrations`, `forwardmeasure-object-storage`, `forwardmeasure-authzen`, `forwardmeasure-openworkflow`) build without access to the private platform repository.

## Modules

- `forwardmeasure-java-core-bom` — BOM for the core OSS modules
- `forwardmeasure-core-typed-data` — `@PassThrough` and ArchUnit typed-data/JSON naming rules
- `forwardmeasure-core-identifiers` — DID, DID URL, and `TenantId` value types
- `forwardmeasure-core-dependency-retry` — shared retry/backoff policy and helper
- `forwardmeasure-core-outbound-http` — one request to one approved destination: exact host, checked addresses, no key on a redirect, no retry
- `forwardmeasure-core-api-contracts` — RFC 9457 Problem, `EntityKind`, and shared API contracts
- `forwardmeasure-core-server-jaxrs` — shared JAX-RS server filters and problem mapping
- `forwardmeasure-core-netty-http`, `forwardmeasure-core-quarkus-http`, `forwardmeasure-core-spring-http`, `forwardmeasure-core-micronaut-http` — HTTP client/server bindings
- `forwardmeasure-core-quarkus-security`, `forwardmeasure-core-spring-security` — security problem handlers and slow-request filters

## Corrected Companies House API

`forwardmeasure-core-api-contracts` includes a corrected OpenAPI 3.1 version of the UK Companies House
Public Data API, for the 18 read operations we use. It **fixes errors in Companies House's original
specification** that stop clients from being generated or real replies from being read. It is not
issued or endorsed by Companies House. The originals are Crown copyright and are kept unchanged beside
it: see [what was changed and how](forwardmeasure-core-api-contracts/src/main/companies-house/README.md).

Maven coordinates use `com.forwardmeasure.core:forwardmeasure-core-*` and Java packages use `com.forwardmeasure.core.*`.

## Build

```bash
mvn clean install
```
