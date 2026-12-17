# Performance testing

The [JMeter plan](../../performance/wirecheck.jmx) sends synthetic payments to the Docker image that would
ship. After each run, a [database check](../../performance/reconcile.sql) confirms that no payment was lost or
applied twice. The case is [WC-44](test-cases.md#screening-xml-concurrency-and-interfaces).

## Run a profile

Install JMeter 5.6.3 and `jq`, and prepare Docker as described in the
[environment setup](environments.md#configuration-and-execution). On macOS, `brew install jmeter` installs JMeter.

```bash
./scripts/run-performance-tests.sh smoke
./scripts/run-performance-tests.sh load
./scripts/run-performance-tests.sh stress
./scripts/run-performance-tests.sh contention
```

| Profile | Payers | Duration | Use |
| --- | --- | --- | --- |
| `smoke` | 3 | 30 s | Quick check that the plan and the reconciliation work |
| `load` | 10 | 5 min | Baseline response times |
| `stress` | 10, 20, 40, then 80 | 60 s each | Find the point where throughput stops growing |
| `contention` | 20 | 60 s | Find races. It is not a speed measurement. |

The script starts the image and PostgreSQL in their own Compose project, warms the app up for 30 seconds, and
removes both at the end. `PAYERS`, `READERS`, and `DURATION` override a profile. Results, JMeter's HTML report,
and container CPU use stay in `.local/performance-PROFILE.RUN`.

Do not run these profiles against the hosted deployment.

## Workload

| Group | Users | Requests |
| --- | --- | --- |
| Payments | The payers | Create a wire with its own key, release it, settle it, and read it. One wire in ten is returned. |
| Reads | Half as many as the payers | List wires, list settled wires, and read an account. |
| Repeated keys | 5 | All five send the same request with the same key at the same moment. |
| Sign-ins | 1 | Request a new access token every five seconds. |

The run signs in once for each role before it starts, and every request then sends an
[access token](../../README.md#sign-in-to-the-api).

Each user waits 0.5 to 1.5 seconds between requests. Payments use five accounts, so they often change the same
balance. Every request checks the status code, and every payment step checks the wire status. The plan does not include
wires that need approval, screening holds, or the browser pages.

In the `contention` profile, every payment uses one account and there are no pauses.

## Gates

Every profile fails if one of these checks fails or if the app logs an error:

- No request failed.
- The wires, releases, settlements, and returns in the database match the successful responses that JMeter received.
- Each repeated key created one wire.
- No wire has the same status change twice.
- The available and reserved balance of every account equals its opening balance less its open wires.

The `load` profile also has limits for speed:

| Metric, over all requests | Limit | Setting |
| --- | --- | --- |
| p95 response time | Less than 500 ms | `MAX_P95_MS` |
| Median response time | Less than 200 ms | `MAX_MEDIAN_MS` |
| Throughput | At least 15 requests/s | `MIN_THROUGHPUT` |

The limits apply to the computer described below. On other hardware, change a limit or turn it off with an empty
value, for example `MAX_P95_MS= ./scripts/run-performance-tests.sh load`. The other profiles check correctness only, unless a
setting is given.

A failed gate ends the run with an error and names the metric, the limit, and the measured value:

```text
FAIL  3 payers, p95 response time: limit < 5 ms, actual 62 ms
FAIL  Accounts with a wrong balance: expected 0, actual 1
```

## Verified baseline

Measured on 2026-12-17 with commit `c416e04`. The app and PostgreSQL 16.16 shared a Colima virtual
machine with 2 CPUs and 3 GiB of memory on an Apple M4. JMeter ran on the same computer, outside the virtual
machine. These numbers describe that setup only.

`load`, 10 payers for 5 minutes:

| Request | Samples | Errors | Median ms | p95 ms | p99 ms | Requests/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Create wire | 721 | 0 | 8 | 16 | 20 | 2.4 |
| Release wire | 718 | 0 | 8 | 16 | 20 | 2.4 |
| Settle wire | 714 | 0 | 7 | 13 | 19 | 2.4 |
| Return wire | 71 | 0 | 8 | 14 | 18 | 0.2 |
| Read wire | 713 | 0 | 4 | 8 | 10 | 2.4 |
| List wires | 496 | 0 | 4 | 9 | 14 | 1.7 |
| List settled wires | 495 | 0 | 4 | 9 | 12 | 1.7 |
| Read account | 492 | 0 | 4 | 8 | 10 | 1.7 |
| Repeat key, five at once | 1115 | 0 | 11 | 22 | 28 | 3.7 |
| Get token | 61 | 0 | 85 | 95 | 230 | 0.2 |
| **All requests** | 5596 | 0 | 6 | 17 | 64 | 18.6 |

`contention` completed 153,184 requests at 2,535 requests per second without an error. All profiles passed every check.

| Check after `contention` | Expected | Actual |
| --- | ---: | ---: |
| Wires from distinct keys | 22,934 | 22,934 |
| Wires from repeated keys | 5,575 | 5,575 |
| Releases | 22,927 | 22,927 |
| Settlements | 22,920 | 22,920 |
| Returns | 2,291 | 2,291 |
| Available balance of the five accounts | 244,847,222.93 | 244,847,222.93 |

These counts include the warm-up, which the response times leave out.

## Before and after token sign-in

Until `v0.6.1`, every API request checked a bcrypt password hash, and throughput stopped at about 32 requests per second.
[WC-D-004](../defect-reports/WC-D-004-password-check-limits-throughput.md) describes the cause, the experiment that
confirmed it, and the fix.

| Profile | Requests/s before | Requests/s after | Median ms before | Median ms after | p95 ms before | p95 ms after | App CPU before | App CPU after |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `load`, 10 payers | 16.9 | 18.6 | 77 | 6 | 249 | 17 | 101% | 11% |
| `stress`, 10 payers | 16.6 | 18.1 | 83 | 7 | 243 | 19 | 95% | 16% |
| `stress`, 20 payers | 27.0 | 32.2 | 203 | 5 | 468 | 13 | 156% | 14% |
| `stress`, 40 payers | 32.4 | 59.8 | 949 | 3 | 1184 | 9 | 186% | 16% |
| `stress`, 80 payers | 32.3 | 116.3 | 2779 | 2 | 3115 | 6 | 185% | 15% |

CPU is a share of one CPU, and the app could use two. After the fix, the pauses between requests limit the throughput.
The `stress` steps therefore no longer show the limit of the app. With `PAYERS="160 320 640"`, it served 902 requests per
second at 640 payers, with a median of 3 ms and no errors. The limit was not reached.

The `contention` profile is not in the table. Before the fix, it ran with weaker password hashes to get requests to the
database at the same time.

## Limits

- The database starts almost empty. The effect of a large wire history is not measured.
- Five minutes is too short to show a slow memory leak.
- The app and database share two CPUs, so the results do not predict other hardware.

The [planted-fault check](../evidence/phase7-performance-check.md) shows which profiles find a concurrency fault.
