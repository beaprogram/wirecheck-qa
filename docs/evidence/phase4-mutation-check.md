# Phase 4 planted-bug check

This check shows that the [business scenarios](../qa/bdd-scenarios.md) fail when
a payment rule breaks. Each bug was planted on its own in a separate copy of the
source, and the `full` run was repeated against that copy. None of the bugs
were added to this repository.

| Item | Value |
| --- | --- |
| Date | 2026-12-17 |
| Source | The code committed as `1ba93f6` |
| Command | `./scripts/run-api-tests.sh full` |
| Environment | Local disposable app and PostgreSQL 16.16, Java 21 |
| Unmodified result | 30 API tests and 31 scenarios, all passing |

An earlier run planted the first three bugs together, before the WC-25 scenarios
existed. Its logs were not kept. This run replaces it and adds the fourth bug.

## Results

| Bug | API tests failed | Scenarios failed | Cases |
| --- | ---: | ---: | --- |
| 1. A return does not credit the account | 1 of 30 | 2 of 31 | WC-27, WC-29 |
| 2. The self-approval check is removed | 1 of 30 | 1 of 31 | WC-16 |
| 3. A suspected duplicate is not stopped | 1 of 30 | 2 of 31 | WC-20, WC-21 |
| 4. Approval and release do not rescreen | 0 of 30 | 2 of 31 | WC-25 |

In this run, only the scenarios detected bug 4 over HTTP. The API suite had no late
screening test. That gap is now closed, as the [rerun](#rerun-after-the-gap-was-closed)
shows. The service integration tests also cover that rule, but they were not part
of this check.

All changes are in [WireService.java](../../wire-service/src/main/java/com/wirecheck/WireService.java).
The messages below come from the Cucumber JSON report. Response headers are omitted.

## Bug 1: a return does not credit the account

Change in `applyReturn`:

```diff
-        store.credit(returned);
```

| Feature | Scenario | Failed step |
| --- | --- | --- |
| Settlement, rejection and return | A settled wire is returned in full | And the account has 30000.00 available and 0.00 reserved |
| Settlement, rejection and return | Filing the same return twice credits the account once | And the account has 30000.00 available and 0.00 reserved |

Both scenarios reported:

```text
java.lang.AssertionError: Available balance is 29900.75, expected 30000.00 expected [0] but found [-1]
```

## Bug 2: the self-approval check is removed

Change in `approve`:

```diff
-        if (wire.createdBy().equals(actor)) {
+        if (false) {
```

| Feature | Scenario | Failed step |
| --- | --- | --- |
| Independent approval of large wires | Holding both roles does not allow self-approval | Then the attempt is refused with SELF_APPROVAL |

```text
java.lang.AssertionError: 5 expectations failed.
Expected status code <403> but was <500>.
```

The wire was still not approved. The database constraint
`CHECK (approved_by IS DISTINCT FROM created_by)` rejected the update, which
caused the HTTP 500. The scenario failed because the published `SELF_APPROVAL`
refusal was missing. It did not show that money could move.

## Bug 3: a suspected duplicate is not stopped

Change in `progressValidated`:

```diff
-        if (wire.status() == WireStatus.ON_HOLD || wire.duplicateBlocksProcessing()) {
+        if (wire.status() == WireStatus.ON_HOLD) {
```

| Feature | Scenario | Failed step |
| --- | --- | --- |
| Retries and suspected duplicates | A suspected duplicate needs the maker's confirmation | Then the wire is awaiting duplicate confirmation |
| Retries and suspected duplicates | Matching payments are suspected for 24 hours, example with 24 hours and 0 seconds | Then the wire is awaiting duplicate confirmation |

Both scenarios reported:

```text
java.lang.AssertionError: 1 expectation failed.
JSON path status doesn't match.
Expected: VALIDATED
  Actual: APPROVED
```

## Bug 4: approval and release do not rescreen

The same lines were removed from both `approve` and `release`:

```diff
-        wire = screenForHold(wire, actor, now);
-        if (wire.status() == WireStatus.ON_HOLD) {
-            return wire;
-        }
```

| Feature | Scenario | Failed step | Actual status |
| --- | --- | --- | --- |
| Screening holds | A creditor listed after submission is held at approval | Then the wire is on hold | APPROVED |
| Screening holds | A creditor listed after approval is held at release | Then the wire is on hold | RELEASED |

The first scenario reported the message below. The second differed only in its
actual status.

```text
java.lang.AssertionError: 1 expectation failed.
JSON path status doesn't match.
Expected: ON_HOLD
  Actual: APPROVED
```

## Rerun after the gap was closed

Bugs 2 and 4 were planted again on 2026-12-17 in copies of `aff4b84`. That revision
adds two API tests for rescreening and maps constraint violations to business errors.
The unmodified source passed all 32 API tests and 31 scenarios.

| Bug | API tests failed | Scenarios failed | Change from the first run |
| --- | ---: | ---: | --- |
| 2. The self-approval check is removed | 1 of 32 | 1 of 31 | The response is now HTTP 422 with `DATA_RULE_VIOLATION`, not HTTP 500 |
| 4. Approval and release do not rescreen | 2 of 32 | 2 of 31 | The API suite now detects it |

The `regression` group therefore catches bug 4 without the scenarios:

| API test | Expected status | Actual status |
| --- | --- | --- |
| `WireApiTest.rescreensBeforeApproval` | ON_HOLD | APPROVED |
| `WireApiTest.rescreensBeforeRelease` | ON_HOLD | RELEASED |

```text
JSON path status doesn't match.
Expected: ON_HOLD
  Actual: APPROVED
```

Bug 2 still fails both suites because the `SELF_APPROVAL` refusal is missing. See
[WC-D-003](../defect-reports/WC-D-003-constraint-violation-http-500.md) for the HTTP 500.

## Repeat the check

1. Copy the working tree to a new directory, without `.git`, `.local`, `.env`, or `target`.
2. Apply one change from this page to the copy.
3. Run `./scripts/run-api-tests.sh full` in the copy and compare the failed scenarios.
