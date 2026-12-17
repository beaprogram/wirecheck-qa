# WireCheck release 1.0 test summary report

This report closes the [test plan](test-plan.md). Every number below comes from a recorded run, and each section links to
its evidence.

| Item | Value |
| --- | --- |
| Release revision | `08fff2d` on `main`. Later commits change only documentation. |
| Pipeline run | [GitHub Actions run 50176723592](https://github.com/beaprogram/wirecheck-qa/actions/runs/50176723592) |
| Hosted demo | [wirecheck.onrender.com](https://wirecheck.onrender.com), deployed from the same run |
| Test period | December 14 to 17, 2026 |
| Data | Synthetic accounts, users, names, and messages only |

## Verdict

Every required suite passes on the release revision, balances reconcile after every money-moving suite, and all nine
recorded defects are verified fixed. The [exit criteria](test-strategy.md#entry-and-exit) are met, with the deviations and
open questions below. Five of the nine defects, including the only critical one, were found by the exploratory session
after all scripted suites passed.

## Results on the release revision

| Suite | Tests | Result |
| --- | ---: | --- |
| Service, unit and PostgreSQL integration | 95 | All passed |
| Smoke group | 3 | All passed |
| HTTP API | 41 | All passed |
| Cucumber scenarios | 33 | All passed |
| Browser, local Chrome and Selenium container | 13 each | All passed |
| Release: end to end, PAT before and after the upgrade, settlement job, demo reset | 3, 8 twice, 1, 1 | All passed. PAT changed no table. |
| Postman collection with Newman | 24 requests, 48 assertions | All passed |
| Performance `smoke` | 248 requests | No errors. Wire, release, settlement, and return counts match. |
| Secret scan, full history | 61 commits | No secrets found |
| Hosted PAT on Render | 8 | All passed. The new revision answered after 66 s. |

The [Allure report](https://beaprogram.github.io/wirecheck-qa/) of the run combines the API, scenario, browser, and
release suites: 99 tests, all passed.

The numbers before Phase 9 are in the [pipeline evidence](../evidence/phase8-ci-check.md): 84 service tests, 31 scenarios,
and the same counts for the other suites. Phase 9 added 11 service tests, 2 scenario examples, and new assertions in the end
to end and browser suites.

## Results by phase

| Phase | What was measured | Result | Evidence |
| --- | --- | --- | --- |
| 1 | Service build and local lifecycle | Wire from entry to return reconciled. Two defects found and fixed before the first commit. | [WC-D-001](../defect-reports/WC-D-001-invalid-uuid-problem-code.md), [WC-D-002](../defect-reports/WC-D-002-docker-maven-checksum.md) |
| 3 and 4 | HTTP suite and Cucumber against four planted bugs | Every planted bug failed at least one scenario. The HTTP suite missed one of the four, a missing rescreen. | [Phase 4 check](../evidence/phase4-mutation-check.md) |
| 5 | Browser suite against four planted bugs | Each one failed 1 or 2 of 12 tests, in both browser modes | [Phase 5 check](../evidence/phase5-ui-mutation-check.md) |
| 6 | Release checks against nine planted changes | Each change failed a named step, including an edited migration and three settlement file faults | [Phase 6 check](../evidence/phase6-release-mutation-check.md) |
| 7 | Load, stress, and contention runs | Contention caught a planted lost update 475 times, while the functional suites and a 5 minute load caught it once or not at all. A password check per request capped throughput at 32 requests per second. | [Phase 7 check](../evidence/phase7-performance-check.md), [WC-D-004](../defect-reports/WC-D-004-password-check-limits-throughput.md) |
| 7 | `load` baseline, 10 payers for 5 minutes | 5,596 requests, no errors, median 6 ms, p95 17 ms, 18.6 requests per second. Every balance reconciled. | [Performance](performance.md#verified-baseline) |
| 8 | Both pipelines and the hosted demo | Every suite passed in GitHub Actions and Jenkins. A forced PAT failure on Render rolled back to the previous image, which passed PAT. | [Phase 8 check](../evidence/phase8-ci-check.md) |
| 9 | Exploratory session ET-01 | Five bugs and five questions | [Session notes](../exploratory/et-01-session.md) |

## Defects

| Defect | Severity | Found by | Status |
| --- | --- | --- | --- |
| [WC-D-001](../defect-reports/WC-D-001-invalid-uuid-problem-code.md) Invalid wire UUID omitted its problem code | Major | Phase 1 service checks | Verified |
| [WC-D-002](../defect-reports/WC-D-002-docker-maven-checksum.md) Clean Docker build failed during Maven verification | Blocker | Phase 1 build | Verified |
| [WC-D-003](../defect-reports/WC-D-003-constraint-violation-http-500.md) Constraint violations surfaced as HTTP 500 | Minor | Phase 4 planted bug | Verified |
| [WC-D-004](../defect-reports/WC-D-004-password-check-limits-throughput.md) Password check on every request limited throughput | Major | Phase 7 stress run | Verified |
| [WC-D-005](../defect-reports/WC-D-005-form-amount-formats.md) The form accepted exponents, signs, and other digits | Minor | ET-01 | Verified |
| [WC-D-006](../defect-reports/WC-D-006-watchlist-match-avoided.md) Spelling changes avoided a watchlist match | Critical | ET-01 | Verified |
| [WC-D-007](../defect-reports/WC-D-007-past-value-date-on-release.md) A late release kept the past value date | Major | ET-01 | Verified |
| [WC-D-008](../defect-reports/WC-D-008-page-number-overflow.md) A large page number showed a negative page | Minor | ET-01 | Verified |
| [WC-D-009](../defect-reports/WC-D-009-page-errors.md) Pages answered errors with JSON or the Whitelabel page | Minor | ET-01 | Verified |

No defect is open. The [traceability matrix](traceability-matrix.md#defects) links each one to its requirement and cases.

## Coverage

All 11 business rules and 8 system requirements in the [traceability matrix](traceability-matrix.md) have automated
cases, 61 in total in the [case catalog](test-cases.md). WC-57, the rollback on Render, runs only when started by hand.

These are known gaps, recorded in the matrix and the strategy:

- Browsers other than Chrome, small screens, and a full accessibility review.
- Screening uses exact matching after normalization. A name with an extra word, such as a company suffix, is not held.
- The simulator has no real payment network, so messages are checked against teaching schemas only.
- The hosted demo runs on a free tier. PAT cannot tell two instances of the same commit apart, and the `stable` tag can
  name a failed image after a rollback. Both are described in the [deployment guide](ci-cd.md#limits).

## Deviations from the plan

| Plan | Actual | Effect |
| --- | --- | --- |
| One exploratory session of 60 to 90 minutes | ET-01 used 4 minutes. Its charter also ends a session when every area has been tried, and that came first. The tester was an AI agent that sends probes in batches. | The areas were covered, but with less depth and no look at how the pages appear in a real browser. A second session by a person is recommended. |
| Jenkins nightly | Jenkins ran on one computer with no permanent controller. Builds were started by hand, and the nightly schedule has not started one by itself. | Each push still runs every suite in GitHub Actions |

## Open questions

These came from ET-01 and do not block the release. Each has an owner decision recorded in the
[session notes](../exploratory/et-01-session.md#findings-and-triage).

| ID | Question | Decision |
| --- | --- | --- |
| Q1 | Are leading zeros in a domestic account number significant for the duplicate check? | Deferred to the payments reviewer |
| Q2 | Should screening catch a name with an extra word? | Deferred. Needs fuzzy matching. |
| Q3 | Should creditor names refuse direction override characters? | Deferred. Screening already ignores them. |
| Q4 | Should a blank return reason name the field? | Won't fix for release 1.0 |
| Q5 | Should the API refuse JSON exponents and quoted amounts? | Won't fix |
