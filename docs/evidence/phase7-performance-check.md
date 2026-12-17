# Phase 7 planted-fault check

This check shows whether the [performance runs](../qa/performance.md) notice when concurrent payments go wrong. Each
fault was planted on its own in a separate copy of the source. Neither was added to this repository.

| Item | Value |
| --- | --- |
| Date | 2026-12-17 |
| Source | The service code of `v0.6.1` |
| Commands | `./scripts/run-performance-tests.sh`, `./scripts/run-api-tests.sh full`, and `./mvnw -B clean verify` |
| Environment | JMeter 5.6.3, Docker image and PostgreSQL 16.16 in a virtual machine with 2 CPUs |
| Unmodified result | Every run passes |

## Lost balance update

Release reads the reserved balance without a row lock, subtracts the amount in Java, and writes the result. A
payment that commits in between is overwritten.

| Run | Result |
| --- | --- |
| Service tests | 76 of 76 passed |
| API and Cucumber | 37 of 37 and 31 of 31 passed |
| `load`, 1 minute | Passed |
| `load`, 5 minutes | Failed. 1 of 5,020 requests had an error, and 1 account had a wrong balance. |
| `contention`, 1 minute | Failed. 475 requests had an error, and the account had a wrong balance. |

The failed requests were releases that returned 422, because the reserved balance had become too low.

The functional suites do not find this fault, and the `load` profile finds it only by chance. The `contention`
profile was added for this reason.

## Missing lock on the idempotency key

Requests with the same key are no longer processed one at a time.

| Run | Result |
| --- | --- |
| Service tests | 1 of 76 failed, `concurrentIdenticalSubmissionsProduceOneWire` |
| `load`, 1 minute | Failed. 34 repeated requests returned 409 instead of the existing wire. |

The unique constraint on the key still prevented a second wire, so the balances were correct.
