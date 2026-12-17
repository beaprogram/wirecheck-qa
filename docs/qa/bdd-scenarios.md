# Business scenarios

The [feature files](../../qa-automation/src/test/resources/features/) describe
WireCheck's payment rules in business language. Cucumber 8.1.0 runs them over
HTTP against a running WireCheck instance.

| Feature | Rules | Cases |
| --- | --- | --- |
| [Independent approval](../../qa-automation/src/test/resources/features/approval.feature) | BR-02, BR-05, SYS-01, SYS-03 | WC-08, WC-15, WC-16, WC-33 |
| [Available funds](../../qa-automation/src/test/resources/features/funds.feature) | BR-02, BR-03 | WC-09, WC-10, WC-11 |
| [Retries and duplicates](../../qa-automation/src/test/resources/features/retries_and_duplicates.feature) | BR-06, BR-07 | WC-17, WC-18, WC-20, WC-21 |
| [Screening holds](../../qa-automation/src/test/resources/features/screening.feature) | BR-02, BR-05, BR-08 | WC-22, WC-23, WC-24, WC-25, WC-58 |
| [Settlement and returns](../../qa-automation/src/test/resources/features/settlement_and_returns.feature) | BR-02, BR-09, SYS-01 | WC-27, WC-28, WC-29, WC-30 |
| [Value dates](../../qa-automation/src/test/resources/features/value_dates.feature) | BR-04 | WC-12, WC-13, WC-14 |

Field validation, response contracts, paging, and simultaneous requests stay in
the [TestNG suite](api-automation.md).

For WC-25, the QA bootstrap adds the creditor to the watchlist table after
submission. The service then rescreens the wire when the checker approves or releases it.

## Run the scenarios

Prepare Java 21 and Docker as described in the [environment
setup](environments.md#configuration-and-execution), then run this from the
repository root:

```bash
./scripts/run-api-tests.sh bdd
./scripts/run-api-tests.sh full
```

Use `bdd` for the scenarios alone. Use `full` as the single CI target. It runs
the API tests and the scenarios in one Maven pass through the `full-tests`
profile. Both suites run even if the first one fails, and any failure fails the build.

`full` includes every API test, which today is the same set as the `regression`
group. It leaves out the [browser suite](ui-automation.md), which needs Chrome.

The runner uses the same disposable app and database as the TestNG groups. It
saves `cucumber.html`, `cucumber.json`, and the Surefire XML under
the run's `.local/api-*/reports` directory.

To select scenarios by case or rule, point Maven at an instance that is already
running the QA bootstrap. Set the [same variables](api-automation.md#run-the-suite)
as for the TestNG suite.

```bash
./mvnw -B -pl qa-automation -Pbdd-tests '-Dcucumber.filter.tags=@WC-20 or @BR-04' test
```

## Write a scenario

- Tag each scenario or example table with its case ID. Tag it, or its feature, with the rule ID.
- Describe the business action and its outcome. Keep paths, payloads, and
  status codes in [WireSteps](../../qa-automation/src/test/java/com/wirecheck/qa/WireSteps.java),
  which uses the same HTTP client and fixtures as the TestNG suite.
- Steps worded as "tries to" expect a refusal, which the next step checks
  by its published problem code. Every other action must succeed.
- Submit to "a new creditor" before changing the watchlist. The one-off name
  keeps the new entry from holding another scenario's wire.
- Scenarios run one at a time because they share the QA clock. A scenario
  that sets the time restores the clock when it ends.

Cucumber 8 deprecates its TestNG runner, so the scenarios use the JUnit Platform
engine. The Maven profiles name their Surefire providers explicitly because both frameworks are on the test classpath.

## Verified baseline

| Run | Tests run | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| Cucumber scenarios (`bdd`) | 33 | 0 | 0 | 0 |
| API tests and scenarios (`full`) | 74 | 0 | 0 | 0 |

The count includes each example row. The [planted-bug check](../evidence/phase4-mutation-check.md)
records which scenarios fail when a payment rule is broken.
