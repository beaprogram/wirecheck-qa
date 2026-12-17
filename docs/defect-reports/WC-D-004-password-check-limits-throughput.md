# WC-D-004 Password check on every request limits API throughput

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Major |
| Type | Performance |
| Priority | P2, fix before the hosted deployment |
| Affected revision | `v0.6.1` and earlier |
| Environment | Docker image and PostgreSQL 16.16 sharing a virtual machine with 2 CPUs and 3 GiB on an Apple M4, JMeter 5.6.3 on the same computer |
| Requirement and case | SYS-03 and SYS-06, [WC-44](../qa/test-cases.md#screening-xml-concurrency-and-interfaces) and [WC-52 to WC-54](../qa/test-cases.md#access-tokens) |
| Fix commit | `c416e04` `fix(auth): issue short-lived tokens so requests skip the bcrypt check` |
| Retest revision | `c416e04` |

## Preconditions and synthetic data

The image with its seeded demo users and five synthetic accounts that the
[performance runner](../qa/performance.md) creates in its own database.

## Reproduction

1. Check out `v0.6.1`, and take `performance/` and `scripts/run-performance-tests.sh` from commit `e133609`.
2. Run `./scripts/run-performance-tests.sh stress`.
3. Compare the throughput, the median, and the CPU use of each step.

## Expected and observed

Expected: throughput grows with the number of users until the payment work or the database limits it.

Observed: throughput stops at about 32 requests per second, when the app uses both CPUs. More users only wait longer.

| Payers | Requests/s | Errors | Median ms | p95 ms | App CPU, of 200% | Database CPU |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 16.6 | 0 | 83 | 243 | 95% | 2% |
| 20 | 27.0 | 0 | 203 | 468 | 156% | 1% |
| 40 | 32.4 | 0 | 949 | 1184 | 186% | 2% |
| 80 | 32.3 | 0 | 2779 | 3115 | 185% | 2% |

Reading an account took as long as releasing a wire, so the cost was not in the payment work.

## Triage

- **Severity is major.** Every API client is affected, and 40 users already wait about a second for each request. A host with
  less CPU reaches the limit sooner. Payments stayed correct, with no errors and exact balances at every step.
- **Priority is P2.** The planned hosting on a free tier has a small share of one CPU.

## Root cause and fix

The API used HTTP Basic without sessions, so Spring Security checked the bcrypt hash of the password on every request.
A bcrypt check is slow on purpose, and at cost 10 it took about 57 ms of CPU.

To confirm the cause, the 40-payer step was repeated with only the bcrypt cost of the demo users changed:

| Bcrypt cost | Requests/s | Median ms | p95 ms | App CPU, of 200% |
| ---: | ---: | ---: | ---: | ---: |
| 10, as shipped | 32.4 | 949 | 1184 | 186% |
| 4, experiment only | 60.9 | 5 | 12 | 26% |

Lowering the cost is not the fix, because it would weaken the stored passwords. Instead, `POST /api/auth/token` checks the
password once and returns a signed token that is valid for 15 minutes and carries the roles. Later requests verify only the
signature and the expiry. The code is in [TokenApi](../../wire-service/src/main/java/com/wirecheck/TokenApi.java) and
[SecurityConfig](../../wire-service/src/main/java/com/wirecheck/SecurityConfig.java).

The token endpoint and the browser login still use bcrypt. HTTP Basic still works on the API and is marked as deprecated in
the OpenAPI document.

## Retest and adjacent checks

The same profiles were run with token sign-in on the same computer:

| Payers | Requests/s before | Requests/s after | Median ms before | Median ms after | p95 ms before | p95 ms after |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 16.6 | 18.1 | 83 | 7 | 243 | 19 |
| 20 | 27.0 | 32.2 | 203 | 5 | 468 | 13 |
| 40 | 32.4 | 59.8 | 949 | 3 | 1184 | 9 |
| 80 | 32.3 | 116.3 | 2779 | 2 | 3115 | 6 |

The pauses between requests now limit these steps, not the app. At 640 payers, the app served 902 requests per second with a
median of 3 ms and used 38% of one CPU.

These checks cover the tokens:

- Expired, changed, unsigned, and wrongly signed tokens return 401.
- A maker token cannot approve, and a user with both roles cannot approve their own wire.
- Basic authentication follows the same role rules.

**Remaining limits:**

- A client that still uses Basic has the old cost on every request.
- A sign-in still takes about 80 ms, so many sign-ins at once would still use a lot of CPU.
- A token cannot be revoked. A role change takes effect when the token expires, after 15 minutes at most.
