# WC-D-001 Invalid wire UUID omitted its problem code

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Major |
| Affected revision | Phase 1 pre-commit service working copy |
| Environment | Java 21, Spring Boot MockMvc, PostgreSQL 16 Testcontainers |
| Requirement and case | SYS-02, [WC-36](../test-cases.md#screening-xml-concurrency-and-interfaces) |
| Fix commit | `b955e96` `feat: implement the synthetic wire lifecycle and operator UI` |
| Retest revision | `110d46e` `feat: recheck screening before approval and release` |

## Preconditions and synthetic data

The service is running with a valid synthetic API identity. The request uses
`not-a-uuid` as the wire path value.

## Reproduction

1. Authenticate as the synthetic checker.
2. Send `GET /api/v1/wires/not-a-uuid`.
3. Inspect the HTTP status, content type, and JSON problem fields.

```bash
curl -sS -i -u 'checker:WireCheck-Demo-Only!' \
  http://127.0.0.1:8096/api/v1/wires/not-a-uuid
```

## Expected and observed

The contract requires HTTP 400, `application/problem+json`, and the machine
code `INVALID_PARAMETER`. The failing integration response already returned
HTTP 400 and a JSON problem body. It omitted `code`, which caused this assertion
failure in `rejectsFrozenAccountsLowFundsBadInputAndMissingCredentials`.

```text
java.lang.AssertionError: No value at JSON path "$.code"
```

## Root cause and fix

Spring Boot's built-in problem handler ran before WireCheck's API advice for
argument conversion errors. The fix gives [ApiProblems](../../../wire-service/src/main/java/com/wirecheck/ApiProblems.java)
higher precedence so it can add the stable code and field.

## Retest and adjacent checks

The [PostgreSQL test](../../../wire-service/src/test/java/com/wirecheck/WireServicePostgresTest.java)
passed with `./mvnw -B clean verify`. The running Compose service also returned
HTTP 400 with `INVALID_PARAMETER` during the Phase 1 HTTP smoke and the Phase 2 read-only retest.
The same test covers a negative page, missing idempotency key, and unauthenticated access.
