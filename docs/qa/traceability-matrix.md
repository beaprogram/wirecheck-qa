# WireCheck requirements and traceability

The business rule IDs follow the WireCheck service brief. System IDs cover
release and interface requirements. The [case catalog](test-cases.md) describes
the setup and expected result for each case. Where one requirement has both
existing and planned checks, the table identifies the coverage already present.

## Business rules

| Requirement | Test case IDs | Existing automation | Remaining coverage |
| --- | --- | --- | --- |
| BR-01 Required fields, decimal boundaries, supported currencies, and routing | WC-01, WC-02, WC-03, WC-04, WC-05, WC-06, WC-07, WC-60 | [Domain][domain] validation and [Postgres][postgres] international release | Additional data-driven contract cases as rules change |
| BR-02 Funds checks, reservation, debit, and eligible credits | WC-04, WC-08, WC-09, WC-10, WC-25, WC-28, WC-29 | [Domain][domain] account checks and [Postgres][postgres] funds, rollback, and return cases. [Performance][performance] reconciles balances after a load. | None for release 1.0 |
| BR-03 Frozen debtor | WC-11 | [Domain][domain] and [Postgres][postgres] | HTTP rejection verified |
| BR-04 Halifax cutoff, weekends, and holidays | WC-12, WC-13, WC-14, WC-59 | [Domain][domain] clock boundaries and [Postgres][postgres] injected-clock integration, including a release after the value date | HTTP clock cases verified |
| BR-05 Independent maker-checker approval and amount threshold | WC-15, WC-16, WC-23 | [Postgres][postgres] threshold, role denial, direct self-approval check, and compliance flow. [Browser][ui] covers role separation. | None for release 1.0 |
| BR-06 Idempotency, conflict, and concurrent replay | WC-17, WC-18, WC-19, WC-44 | [Postgres][postgres] equivalent normalized requests, changed payload, and same-key concurrency. [Performance][performance] repeats keys under load. | None for release 1.0 |
| BR-07 Duplicate confirmation and search window | WC-20, WC-21 | [Domain][domain] window lookup and [Postgres][postgres] confirmation and expiry. [Browser][ui] covers confirmation. | None for release 1.0 |
| BR-08 Screening holds and compliance decisions | WC-22, WC-23, WC-24, WC-25, WC-58 | [Domain][domain] matching after normalizing case, spacing, accents, and character forms and [Postgres][postgres] hold, clearance, late rescreen, and rejection. [HTTP API][api] covers rescreening at approval and release. [Cucumber][bdd] covers all four cases, including WC-25 rescreening at approval and release. [Browser][ui] covers the hold queue. | Names with extra words need fuzzy matching, see [ET-01 Q2](../exploratory/et-01-session.md#findings-and-triage) |
| BR-09 Teaching XML, settlement, rejection, and return | WC-26, WC-27, WC-28, WC-29, WC-30, WC-31, WC-59 | [XML][xml] schema/parser checks and [Postgres][postgres] release, statuses, references, and returns. [Browser][ui] covers the visible XML. [Release E2E][e2e] reconciles message files with balances. | None for release 1.0 |
| BR-10 Optimistic approval and one reservation | WC-32 | [Postgres][postgres] stale version and racing approvals | HTTP concurrency verified |
| BR-12 Nightly settlement file | WC-45, WC-46, WC-47, WC-48, WC-49, WC-50, WC-51 | [Writer][writer] literal records and overflow. [Postgres][postgres] cutoff, missed nights, and existing files. [Settlement][settlement] reads the file through the copybook and reconciles settlements, returns, and the net movement per account with the database and `pacs.008`. [Browser][ui] covers the journey, and the [release script][release] covers the scheduled job. | None for release 1.0 |

## System and release requirements

| Requirement | Test case IDs | Existing automation | Remaining coverage |
| --- | --- | --- | --- |
| SYS-01 Lifecycle and append-only audit | WC-33, WC-34 | [Domain][domain] transition matrix and [Postgres][postgres] checker rejection, history, and database trigger checks. [Browser][ui] compares the page timeline with the API history. | None for release 1.0 |
| SYS-02 REST contract, problems, reads and paging | WC-35, WC-36, WC-39 | [Postgres][postgres] account detail, problem codes, constraint violations, pagination, and schema generation | HTTP routes and response shapes verified |
| SYS-03 Authentication and role-based controls | WC-16, WC-36, WC-38, WC-52, WC-53, WC-54, WC-56 | [Postgres][postgres] DB-backed login, access tokens, Basic challenge, role access, and CSRF. [Browser][ui] covers each role's session. | None for release 1.0 |
| SYS-04 Operator UI, queue, form errors, and timeline | WC-37, WC-38, WC-39, WC-60, WC-61 | [Postgres][postgres] server-rendered templates, authorization checks, and error pages. [Browser][ui] covers forms, queues, timeline, and paging. [Release E2E][e2e] checks the 403 page. | Other browsers, small screens, and a full accessibility review |
| SYS-05 Build verification and release migration order | WC-40, WC-41, WC-42 | [Postgres][postgres] clean startup with Flyway head and actuator health. [MigrationOrder][order] checks each migration. The [release script][release] checks startup order, restart, and an upgrade from the latest tag. [Both pipelines](ci-cd.md) run the smoke group before the other suites. | None for release 1.0 |
| SYS-06 Performance and post-run reconciliation | WC-44 | [Postgres][postgres] transactional correctness under focused race tests. [Performance][performance] has the JMeter workload, gates, measured results, and reconciliation. | None for release 1.0 |
| SYS-07 Post-application testing and rollback | WC-43, WC-56, WC-57 | [PAT][pat] runs against the local image before and after an upgrade. The [deployment job](ci-cd.md#hosted-demo) runs it against the hosted demo and [rolls back](ci-cd.md#rollback) when it fails. [HostedDemo][hosted] checks that its role cannot write. A [live rollback](../evidence/phase8-ci-check.md#live-deployment-on-render) was rehearsed on Render. | None for release 1.0 |
| SYS-08 Hosted demo data | WC-55 | [HostedDemo][hosted] and the [release script][release] compare the reset with the seed. A [nightly workflow](ci-cd.md#nightly-reset) runs it, and it was [checked live](../evidence/phase8-ci-check.md#live-deployment-on-render). | None for release 1.0 |

## Independent HTTP automation

[WireApiTest][api] now exercises BR-01 through BR-10 and the API portions
of SYS-01 through SYS-03 over HTTP. The automation locations above retain the service baseline alongside the independent HTTP suite. See the [execution notes](api-automation.md)
for group selection, response schemas, and fixture isolation. The
[browser suite](ui-automation.md) covers the operator pages. The [release checks](release-testing.md)
cover deployment order and PAT. The [performance runs](performance.md) hold the load baseline.

## Business scenarios

The [Cucumber scenarios](bdd-scenarios.md) cover BR-02 through BR-09 over HTTP, and
each one carries its case and rule IDs as tags. That page maps every feature to its cases.
The [planted-bug check](../evidence/phase4-mutation-check.md) shows which scenarios fail when a rule breaks.

## Defects

| Defect | Requirement | Case | Status |
| --- | --- | --- | --- |
| [WC-D-001](../defect-reports/WC-D-001-invalid-uuid-problem-code.md) | SYS-02 | WC-36 | Verified |
| [WC-D-002](../defect-reports/WC-D-002-docker-maven-checksum.md) | SYS-05 | WC-40 | Verified |
| [WC-D-003](../defect-reports/WC-D-003-constraint-violation-http-500.md) | SYS-02, BR-05 | WC-16, WC-36 | Verified |
| [WC-D-004](../defect-reports/WC-D-004-password-check-limits-throughput.md) | SYS-03, SYS-06 | WC-44, WC-52, WC-53, WC-54 | Verified |
| [WC-D-005](../defect-reports/WC-D-005-form-amount-formats.md) | BR-01, SYS-04 | WC-37, WC-60 | Verified |
| [WC-D-006](../defect-reports/WC-D-006-watchlist-match-avoided.md) | BR-08 | WC-22, WC-58 | Verified |
| [WC-D-007](../defect-reports/WC-D-007-past-value-date-on-release.md) | BR-04, BR-09 | WC-59 | Verified |
| [WC-D-008](../defect-reports/WC-D-008-page-number-overflow.md) | SYS-04 | WC-39, WC-61 | Verified |
| [WC-D-009](../defect-reports/WC-D-009-page-errors.md) | SYS-04 | WC-38, WC-61 | Verified |

The [test summary report](test-summary-report.md) has the final results. [ET-01](../exploratory/et-01-session.md) found WC-D-005 to WC-D-009.

## Automation locations

| Short name | Repository location |
| --- | --- |
| Domain | [DomainRulesTest.java][domain] |
| Postgres | [WireServicePostgresTest.java][postgres] |
| XML | [WireXmlTest.java][xml] |
| HTTP API | [WireApiTest.java][api] |
| BDD | [Feature files][bdd] |
| Browser | [WireUiTest.java][ui] |
| MigrationOrder | [MigrationOrderTest.java][order] |
| Release E2E | [WireE2eTest.java][e2e] |
| PAT | [WirePatTest.java][pat] |
| HostedDemo | [HostedDemoTest.java][hosted] |
| Settlement | [SettlementFileTest.java][settlement] |
| Writer | [SettlementFileTest.java][writer] in the service |
| Release script | [run-release-tests.sh][release] |
| Performance | [run-performance-tests.sh][performance] |

[domain]: ../../wire-service/src/test/java/com/wirecheck/DomainRulesTest.java
[postgres]: ../../wire-service/src/test/java/com/wirecheck/WireServicePostgresTest.java
[xml]: ../../wire-service/src/test/java/com/wirecheck/WireXmlTest.java

[hosted]: ../../wire-service/src/test/java/com/wirecheck/HostedDemoTest.java
[order]: ../../wire-service/src/test/java/com/wirecheck/MigrationOrderTest.java
[e2e]: ../../qa-automation/src/test/java/com/wirecheck/qa/WireE2eTest.java
[pat]: ../../qa-automation/src/test/java/com/wirecheck/qa/WirePatTest.java
[settlement]: ../../qa-automation/src/test/java/com/wirecheck/qa/SettlementFileTest.java
[writer]: ../../wire-service/src/test/java/com/wirecheck/SettlementFileTest.java
[release]: ../../scripts/run-release-tests.sh
[performance]: ../../scripts/run-performance-tests.sh
[ui]: ../../qa-automation/src/test/java/com/wirecheck/qa/WireUiTest.java
[bdd]: ../../qa-automation/src/test/resources/features/
[api]: ../../qa-automation/src/test/java/com/wirecheck/qa/WireApiTest.java
