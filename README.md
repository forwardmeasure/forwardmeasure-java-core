# forwardmeasure-java-core

Apache-2.0 core shared Java libraries extracted from `forwardmeasure-platform` so open-source ForwardMeasure libraries (`forwardmeasure-jpa`, `forwardmeasure-testcontainers`, `forwardmeasure-database-migrations`, `forwardmeasure-object-storage`, `forwardmeasure-authzen`, `forwardmeasure-openworkflow`) build without access to the private platform repository.

## Modules

- `forwardmeasure-java-core-bom` — BOM for the core OSS modules
- `forwardmeasure-platform-typed-data` — `@PassThrough` and ArchUnit typed-data/JSON naming rules
- `forwardmeasure-platform-identifiers` — DID, DID URL, and `TenantId` value types
- `forwardmeasure-platform-dependency-retry` — shared retry/backoff policy and helper
- `forwardmeasure-platform-api-contracts` — RFC 9457 Problem, `EntityKind`, and shared API contracts

Maven coordinates (`com.forwardmeasure.platform:*`) are preserved for full source and binary compatibility across existing consumers.

## Build

```bash
mvn clean install
```
