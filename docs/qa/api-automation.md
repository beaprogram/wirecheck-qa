# HTTP API automation

The `qa-automation` module uses REST Assured 7.0.0 and TestNG 7.12.0.
The POM pins the GPath modules and Groovy 5.1.3. The suite uses HTTP
against a running WireCheck instance with its own PostgreSQL database.

## Run the suite

From the repository root, select Java 21 and a running Docker engine.
If using WireCheck's SSD Colima profile, follow the [local environment
setup](environments.md#configuration-and-execution) first.

```bash
./scripts/run-api-tests.sh smoke
./scripts/run-api-tests.sh api
./scripts/run-api-tests.sh regression
```

Use `smoke` for health, creation through release, and idempotency. The
`api` and `regression` groups both select all current HTTP cases. Use
`full` to run them together with the [business scenarios](bdd-scenarios.md). The
runner starts PostgreSQL on a random loopback port, starts the QA app
on another random loopback port, and tears both down after saving
TestNG reports, Maven output, and app logs under `.local/api-*`.

A plain `./mvnw -B clean verify` runs the service's unit and PostgreSQL
integration tests. Activate `api-tests` when an HTTP target has been
provisioned separately.

```bash
./mvnw -B -pl qa-automation -Papi-tests -Dgroups=api test
```

The external command reads `BASE_URL`, `WIRECHECK_QA_KEY`, and the
`WIRECHECK_MAKER_USERNAME` and `WIRECHECK_MAKER_PASSWORD` pairs with
corresponding `CHECKER`, `COMPLIANCE`, and `DUAL` prefixes. Point it
at a dedicated QA instance. The current smoke group creates wires
using fixtures and is intended for local build verification. Deployed
PAT will select its own checks.

## Test setup and contract

- [ApiClient](../../qa-automation/src/test/java/com/wirecheck/qa/ApiClient.java)
  signs in once for each role and sends the access token with each request. It builds reusable
  request and response specifications. It logs headers
  only on validation failures and masks authorization, cookie, fixture-key,
  and idempotency headers. Each request uses a fresh specification instance.
- [Fixtures](../../qa-automation/src/test/java/com/wirecheck/qa/Fixtures.java)
  creates synthetic accounts through HTTP and uses the application API to
  submit wires and advance their states. Moving the clock also drops the saved tokens, because
  the service checks their expiry against its own clock. Date-dependent tests restore the
  normal clock in a `finally` block. Keep shared clock cases sequential.
- [Response schemas](../../qa-automation/src/test/resources/schemas/)
  cover wire, page, account, events, health, and problem responses.
  Released XML is checked against the application's packaged teaching XSD.
- [WireApiTest](../../qa-automation/src/test/java/com/wirecheck/qa/WireApiTest.java)
  verifies the endpoint inventory, maker-checker permissions and self-approval,
  money and calendar boundaries, screening, duplicates, settlement and returns,
  and simultaneous approvals. The losing approval may encounter either a stale
  version or an already-advanced state. The test checks HTTP 409 and a single
  reservation and approval event.

- [SettlementFileTest](../../qa-automation/src/test/java/com/wirecheck/qa/SettlementFileTest.java)
  generates the [nightly settlement file](../domain/settlement-file.md) on demand. The
  [Copybook](../../qa-automation/src/test/java/com/wirecheck/qa/utils/Copybook.java) parser takes every field
  position from `WIRESETL.cpy`. The service writes the file with its own widths, so a
  position that is wrong on either side fails the comparison. These tests also read the database, using the
  `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` settings.

## Fixture boundary

The [QA bootstrap](../../wire-service/src/test/java/com/wirecheck/QaApplication.java)
exists under `src/test`. It needs the `qa` profile and a per-run key. It
provides synthetic account setup, watchlist entries, a mutable clock, settlement files on demand, and a dual-role test
identity for the HTTP self-approval assertion. Keep those capabilities out
of deployable artifacts. A controllable clock could alter value dates or
duplicate windows, and synthetic fixture creation could modify real balances.
The normal service JAR contains neither the bootstrap nor its fixture controller.
A service test checks that the fixture routes return 404 on the default profile
and that the bootstrap compiles only to the test classes.

## Verified baseline

| Run | Tests run | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| TestNG smoke | 3 | 0 | 0 | 0 |
| TestNG API | 40 | 0 | 0 | 0 |
| TestNG regression | 40 | 0 | 0 | 0 |
| Service Maven verify | 79 | 0 | 0 | 0 |

Smoke is a subset of the API suite. API and regression currently run the
same cases under different group selections.
