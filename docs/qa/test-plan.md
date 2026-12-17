# WireCheck release 1.0 test plan

## Release scope

Verify the wire lifecycle from submission through settlement and full return.
Exercise domestic and international routing, fixed-precision amounts, account
status and reservations, Halifax value dates, independent approval, duplicate
and screening gates, concurrent state changes, ISO teaching messages, API
errors, the nightly settlement file, and browser role queues. The release evidence also covers build
verification, regression, deployment order, performance, and PAT against the hosted
deployment. The service uses synthetic Maritime Harbour Bank data.

## Schedule

| Phase | Work and evidence | Gate |
| --- | --- | --- |
| 0 | Confirm the domain, roles, identifiers, payment messages, and calendar policy. | Review the [domain brief](../domain/wire-transfers.md). |
| 1 | Build the service. Run Maven and verify a local Compose wire through return and balance reconciliation. | Baseline verified. Maven reports contain unit and PostgreSQL integration results. |
| 2 | Review the strategy, cases, traceability, data, environments, and recorded defects. | Approve the release plan and confirm which scenarios remain manual or planned. |
| 3 | Run [HTTP automation](api-automation.md) with schemas, isolated fixtures, and smoke/regression/API groups. | Verify every API route, its negative cases, and the concurrency outcome. |
| 4 | Run the [Cucumber business scenarios](bdd-scenarios.md) with shared HTTP steps. | Review Gherkin and save actual scenario and report results. See the [planted-bug evidence](../evidence/phase4-mutation-check.md). |
| 5 | Run the [Selenium browser suite](ui-automation.md) in headless Chrome. | Verify role flows, forms, queues, XML, and pagination in a real browser. See the [planted-bug evidence](../evidence/phase5-ui-mutation-check.md). |
| 6 | Run the [release checks](release-testing.md) against the shipped image: end-to-end journeys, the [nightly settlement file](../domain/settlement-file.md), deployment order, upgrade, and PAT. | Balances reconcile, migrations apply in order, and PAT identifies the revision. See the [planted-bug evidence](../evidence/phase6-release-mutation-check.md). |
| 7 | Performance. Run the [JMeter workload](performance.md) against a dedicated Compose instance. | Save measured output and pass post-load wire and balance reconciliation. See the [planted-fault evidence](../evidence/phase7-performance-check.md). |
| 8 | CI/CD. Run every suite in [GitHub Actions and Jenkins](ci-cd.md), with a Postman collection run by Newman, Allure reports on GitHub Pages, and a gitleaks scan. Deploy `main` from GitHub Actions to a [hosted environment](#hosted-deployment), then run PAT against its URL. | Retain actual CI evidence for each pipeline. A deployment passes only when PAT passes against the hosted revision. See the [pipeline evidence](../evidence/phase8-ci-check.md). |
| 9 | Close-out. Run one [exploratory session](#exploratory-session). Complete the defect records, traceability matrix, test summary report, and README. | Triage every finding from the session. Verify links, results, and reproducibility. Publish only measured evidence with the release. |

## Hosted deployment

Phase 8 deploys the Docker image and a PostgreSQL database to the Render free tier. GitHub Actions
deploys each commit on `main` and then runs the [PAT suite](release-testing.md#post-application-testing)
against the hosted URL as a gate.

PAT only reads, with its own `VIEWER` user. When it fails, the workflow returns to the previous good image tag. A nightly
reset restores the demo data.

A free instance can take time to start. The workflow waits for the health check to report `UP` and
the expected revision before PAT starts. Assertions are never retried, so a check that fails once fails the gate.
The [deployment guide](ci-cd.md#hosted-demo) has the setup steps and the free tier limits.

## Exploratory session

Phase 9 has one time-boxed session of 60 to 90 minutes. Its records go in `docs/exploratory/`:

- A charter, written before the session starts.
- Session notes with the revision, environment, and time spent.
- The bugs and questions that were found, and how each one was triaged.

Confirmed bugs follow the [defect lifecycle](#defect-lifecycle).

[ET-01](../exploratory/et-01-session.md) met the charter's other end condition, every area tried, after 4 minutes. The
[test summary report](test-summary-report.md#deviations-from-the-plan) records this as a deviation from the planned length.

## Roles and environments

- **Maintainer and release owner** owns the release revision, deployment approval, and any accepted exceptions.
- **QE** maintains cases, prepares isolated fixtures, runs suites and exploratory checks, and signs off on retests.
- **Service owner** diagnoses defects, supplies fix commits and database changes, and verifies ledger invariants.
- **Payments reviewer** checks domain rules and readable acceptance scenarios. Maker, checker, and compliance are application roles used during execution.

One maintainer may cover the engineering roles. Verify services locally on
Compose and Maven against disposable PostgreSQL. Use isolated CI instances
for per-change verification, nightly regression, and performance. The hosted
deployment is reserved for the post-application smoke subset.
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

PAT has passed against the [hosted deployment](../evidence/phase8-ci-check.md#live-deployment-on-render).
That revision is tagged `v0.5.0`. The [upgrade check](release-testing.md#run-the-release-checks)
starts from the latest tag.
