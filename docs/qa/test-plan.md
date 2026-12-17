# WireCheck release 1.0 test plan

## Release scope

Verify the wire lifecycle from submission through settlement and full return.
Exercise domestic and international routing, fixed-precision amounts, account
status and reservations, Halifax value dates, independent approval, duplicate
and screening gates, concurrent state changes, ISO teaching messages, API
errors, and browser role queues. The release evidence also covers build
verification, regression, deployment order, performance, and PAT when a demo
is deployed. The service uses synthetic Maritime Harbour Bank data.

## Schedule

| Phase | Work and evidence | Gate |
| --- | --- | --- |
| 0 | Confirm the domain, roles, identifiers, payment messages, and calendar policy. | Review the [domain brief](../domain/wire-transfers.md). |
| 1 | Build the service. Run Maven and verify a local Compose wire through return and balance reconciliation. | Baseline verified. Maven reports contain unit and PostgreSQL integration results. |
| 2 | Review the strategy, cases, traceability, data, environments, and recorded defects. | Approve the release plan and confirm which scenarios remain manual or planned. |
| 3 | Run [HTTP automation](api-automation.md) with schemas, isolated fixtures, and smoke/regression/API groups. | Verify every API route, its negative cases, and the concurrency outcome. |
| 4 | Run the [Cucumber business scenarios](bdd-scenarios.md) with shared HTTP steps. | Review Gherkin and save actual scenario and report results. See the [planted-bug evidence](../evidence/phase4-mutation-check.md). |
| 5 | Run the [Selenium browser suite](ui-automation.md) in headless Chrome. | Verify role flows, forms, queues, XML, and pagination in a real browser. See the [planted-bug evidence](../evidence/phase5-ui-mutation-check.md). |
| 6 | Run the [release checks](release-testing.md) against the shipped image: end-to-end journeys, settlement files, deployment order, upgrade, and PAT. | Balances reconcile, migrations apply in order, and PAT identifies the revision. See the [planted-bug evidence](../evidence/phase6-release-mutation-check.md). |
| 7 | Run the JMeter workload against a dedicated Compose instance. | Save measured output and pass post-load wire and balance reconciliation. |
| 8 | Add push/PR and scheduled pipelines that run the existing suites and release checks. | Retain actual CI evidence. |
| 9 | Add the Postman collection, Newman run, and exploratory session template. | Retain collection evidence and the owner's completed exploratory note when available. |
| 10 | Deploy only if hosting is approved. | Run PAT against the known revision or mark deployed evidence as out of scope for the local release. |
| 11 | Verify release links, results, and reproducibility. | Publish only measured evidence with the release. |

## Roles and environments

- **Maintainer and release owner** owns the release revision, deployment approval, and any accepted exceptions.
- **QE** maintains cases, prepares isolated fixtures, runs suites and exploratory checks, and signs off on retests.
- **Service owner** diagnoses defects, supplies fix commits and database changes, and verifies ledger invariants.
- **Payments reviewer** checks domain rules and readable acceptance scenarios. Maker, checker, and compliance are application roles used during execution.

One maintainer may cover the engineering roles. Verify services locally on
Compose and Maven against disposable PostgreSQL. Use isolated CI instances
for per-change verification, nightly regression, and performance. A deployed
demo, when approved, is reserved for the post-application smoke subset.
[Environment details](environments.md)

## Test data and evidence

Use only synthetic accounts, identifiers, watchlist entries, and messages.
Capture required starting balances before each economic flow. Create wires
using unique per-case keys and destination identifiers, then reuse a key or
destination intentionally for replay and duplicate cases. Use the injected
clock for calendar boundaries. [Fixture and cleanup plan](test-data.md)

Record the revision, environment, exact command, suite or case IDs, actual
result, evidence location, and tester. Preserve counts from the original
runner output. Mark a case **blocked** when a prerequisite is missing and
**planned** when its automation has yet to be built.

## Defect lifecycle

Record a defect with a case ID, build, environment, synthetic data,
reproduction, expected and observed result, and evidence. Triage severity
and assign an owner. Attach the fix commit, rerun the original case and
the nearest related cases, and mark the defect verified only when evidence
matches the expected result. Reopen a defect if the retest fails.

| Severity | Definition |
| --- | --- |
| Blocker | The build, deployment, or essential verification is stopped with no usable path through the agreed workflow. |
| Critical | Funds are lost, duplicated, or misapplied, or a role bypass permits an unauthorized money movement or release. |
| Major | A required functional path or published contract fails, with limited scope or a viable workaround. |
| Minor | A presentational, documentation, or low-impact experience defect leaves transaction behaviour and access controls intact. |

See the [defect template](defect-template.md) and the [defect reports](../defect-reports/).

## Verified service baseline

The Phase 2 run used service revision `110d46e`, Java 21, and Testcontainers
PostgreSQL. Reproduce it with `./mvnw -B clean verify` from the repository root.

```text
Tests run: 66, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

The release still needs measured load results and PAT against a deployed demo.
The repository has no prior release tag, so the [upgrade check](release-testing.md#limits)
starts from `110d46e`.
