# WC-D-002 Clean Docker build failed during Maven verification

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Blocker for Docker build verification |
| Affected revision | Phase 1 pre-commit Dockerfile working copy |
| Environment | Local Colima, Java 21 Temurin builder, Maven wrapper 3.3.4 and Maven 3.9.16 |
| Requirement and case | SYS-05, [WC-40](../test-cases.md#screening-xml-concurrency-and-interfaces) |
| Fix commit | `a17e241` `build: pin Java, Maven, and the local Docker stack` |
| Retest revision | `110d46e` `feat: recheck screening before approval and release` |

## Preconditions and synthetic data

The original Docker builder used the pinned Temurin JDK image, the project
wrapper, and a cold Maven cache. No transaction data is required.

## Reproduction

1. From the original working copy, run `docker compose up -d --build`.
2. Inspect output for the builder step `./mvnw -B -DskipTests package`.

## Expected and observed

A clean build should verify the Maven distribution and create the service
image. The original build stopped before compiling the service.

```text
Error: Failed to validate Maven distribution SHA-256, your Maven distribution might be compromised.
```

## Root cause and fix

The wrapper selected the Maven tarball when `unzip` was unavailable in the
JDK image. The configured checksum belonged to the ZIP distribution. The
[Dockerfile](../../../Dockerfile) now uses the official digest-pinned Maven
and Java 21 builder. The host wrapper retains its ZIP checksum and Maven
version lock.

## Retest and adjacent checks

The fixed `docker compose up -d --build` completed from the SSD checkout,
and `GET /actuator/health` returned `{"status":"UP"}`. The pinned host
wrapper also ran `./mvnw -B clean verify` successfully.
