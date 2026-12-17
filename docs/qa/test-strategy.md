# WireCheck test strategy

This strategy applies to the synthetic Maritime Harbour Bank wire service,
its operator UI, and the release pipeline. The primary quality goal is
exactly-once balance effects across retries and competing actions, with an
audit trail that explains each state change. Scope includes domestic and
international routing, value dates, approvals, screening, release,
settlement, rejection, full returns, and error responses. Excluded scope
covers live payment networks, production certification, FX conversion,
partial returns, and real customer or sanctions data.

## Test levels

| Level | Tools and reason | Checks |
| --- | --- | --- |
| Unit | JUnit and AssertJ for precise business assertions. Mockito substitutes the holiday and watchlist lookups. | Amount, routing and checksum boundaries, Halifax cutoff and daylight time, screening inputs, and allowed state transitions. |
| Integration | Spring Boot, MockMvc, Flyway and Testcontainers PostgreSQL exercise the application and database together. | Migrations and seeds, authorization and error mapping, idempotent submissions, row-version conflicts, reservations, audit immutability, and transaction rollback. |
| HTTP API | The [REST Assured suite](api-automation.md) drives the running service, with TestNG groups for selective execution. Use JSON Schema and the teaching XSDs to verify response shape. | Endpoint contracts, authentication and role rules, idempotency headers, failures, concurrent approval, and original references in payment messages. |
| Business scenarios | The [Cucumber scenarios](bdd-scenarios.md) describe business outcomes in Gherkin and reuse the HTTP client. | Approval, funds, retries and duplicates, screening, value dates, settlement, and returns. |
| Browser end-to-end | The [Selenium suite](ui-automation.md) exercises real sign-in sessions, controls, and navigation. It uses page objects and the existing `data-testid` attributes. | Role queues, wire entry, inline errors, audit timeline, XML, status filters, and pagination. |
| Release | The [release checks](release-testing.md) run the shipped image with Compose, TestNG, and shell checks. | Complete journeys across three roles, payment message totals, the scheduled settlement file, startup and migration order, an upgrade with existing wires, and PAT. |
| Performance | The [JMeter runs](performance.md) generate repeatable HTTP traffic. A database query then reconciles wires, audit events, and balances. | Creation and read load, repeated idempotency keys, errors, latency distribution, throughput, races on one account, and exactly-once effects. |
| Manual and exploratory | The Compose UI, Swagger UI, and curl support early functional checks. The [Postman collection](ci-cd.md#postman-collection) is a repeatable session that Newman also runs. | Visible error wording, edge sequences, keyboard navigation, unexpected state combinations, and targeted defect retests. |

Use hosted GitHub Actions to verify changes and retain reports. Use Jenkins
for the scheduled regression run. Publish machine-readable results where
available and link the evidence from the release record. The
[CI and deployment guide](ci-cd.md) describes both pipelines.

## Test types and gates

| Type | When to run | Pass condition |
| --- | --- | --- |
| Smoke and build verification | After a clean build and app startup, before regression. | Health is `UP`, an authorized role can complete the smoke wire, the audit is available, and any generated files are accessible. Abort the wider run if a smoke check fails. |
| Sprint testing | During a change to a rule, endpoint, UI action, or migration. | Run the changed requirement's cases and adjacent failure paths. Add or update traceability and retest any linked defect. |
| Regression | For each pull request, before release, and in the nightly Jenkins run. | All required cases for the revision pass with their environment and dataset identified. |
| Integration | On each service change and before packaging. | A clean PostgreSQL container applies current migrations and the Maven suite passes. |
| End-to-end | After build verification in an isolated Compose stack. | Exercise separate maker, checker, and compliance sessions, release and settle a wire, and prove a return restores the balance once. |
| Deployment order | Before cutting a release that changes migration or startup behaviour. | Verify an empty database, each behaviour-changing migration checkpoint, and a data-preserving upgrade from the previous release when such a baseline exists. |
| Post-application testing (PAT) | Immediately after applying a release to a selected deployment. | Execute smoke cases only, using dedicated synthetic data. Record the deployed revision, health, auth and browser evidence, and any case blocked by write permissions. |

## Entry and exit

Enter release verification with an identified revision, approved scope,
reachable target, known migration state, and isolated synthetic fixtures
with starting balances. Record suite versions, commands, and the environment.
Save existing wire IDs and balances before a migration upgrade test.

Exit with required suites passing, a reconciled balance check, and a
disposition for each open defect and blocked case. Block release for failed
build verification, lost or duplicated funds, a role-control bypass, or an
unverified required upgrade path. Record missing evidence as a gap. The performance
baseline must stay within its [agreed limits](performance.md#gates).

## Risk and evidence

| Risk | Primary control | Evidence |
| --- | --- | --- |
| A settlement file loses a settlement or a return, or shifts a field | Copybook-driven parsing, control totals, and reconciliation | Parsed records and net movement per account compared with the database and `pacs.008` |
| Simultaneous actions debit, reserve, or credit twice | Concurrent requests and state-version checks | HTTP outcomes, one winning transition, and before/after balances |
| A cutoff or calendar error assigns the wrong value date | Injected clock and explicit Halifax local-time boundaries | Chosen instant, zone, expected value date, and applicable holiday |
| A maker or checker bypasses approval or a hold | Role-separated sessions and invalid-transition assertions | Response code, resulting state, and unchanged balances |
| A duplicate or return is treated as a new economic movement | Replay checks with matching and changed inputs | Canonical wire ID, single audit event for the effect, and account reconciliation |
| New schema or fixtures break startup or an existing wire | Fresh and upgrade migration checks | Applied Flyway versions and captured pre/post state |
| Shared data or a moving clock makes tests flaky | Per-run fixtures, isolated databases, and serialized clock changes | Run identifier, fixture setup, and cleanup result |
| A watchlist name avoids screening through spelling | Matching after removing case, accents, character forms, invisible characters, punctuation, and spacing | Held wires for each spelling in WC-58. Names with extra words, such as a company suffix, still avoid an exact match. That needs fuzzy matching, which the demo does not have. |
| A wire leaves with a past value date | Release moves a late wire to the current value date and records it | The message date, the audit event, and WC-59 |

See the [test cases](test-cases.md), [traceability matrix](traceability-matrix.md),
and [environment requirements](environments.md) for execution details.
