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

Each user waits 0.5 to 1.5 seconds between requests. Payments use five accounts, so they often change the same
balance. Every request checks the status code, and every payment step checks the wire status. The plan does not include
wires that need approval, screening holds, or the browser pages.

In the `contention` profile, every payment uses one account and there are no pauses. The profile also lowers the
bcrypt cost of the demo passwords in its own database. At the normal cost, the password check spaces the requests
out and hides races.

## Checks after the run

The script fails if any of these checks fails or if the app logs an error:

- No request failed.
- The wires, releases, settlements, and returns in the database match the successful responses that JMeter received.
- Each repeated key created one wire.
- No wire has the same status change twice.
- The available and reserved balance of every account equals its opening balance less its open wires.

Response times do not fail a run, because no target has been agreed.

## Verified baseline

Measured on 2026-12-17 with the service code of `v0.6.1`. The app and PostgreSQL 16.16 shared a Colima virtual
machine with 2 CPUs and 3 GiB of memory on an Apple M4. JMeter ran on the same computer, outside the virtual
machine. These numbers describe that setup only.

`load`, 10 payers for 5 minutes:

| Request | Samples | Errors | Median ms | p95 ms | p99 ms | Requests/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Create wire | 672 | 0 | 69 | 200 | 271 | 2.2 |
| Release wire | 669 | 0 | 69 | 232 | 303 | 2.2 |
| Settle wire | 665 | 0 | 70 | 213 | 268 | 2.2 |
| Return wire | 66 | 0 | 73 | 196 | 324 | 0.2 |
| Read wire | 664 | 0 | 69 | 206 | 288 | 2.2 |
| List wires | 452 | 0 | 67 | 201 | 287 | 1.5 |
| List settled wires | 450 | 0 | 68 | 202 | 267 | 1.5 |
| Read account | 449 | 0 | 66 | 203 | 273 | 1.5 |
| Repeat key, five at once | 972 | 0 | 199 | 283 | 333 | 3.3 |
| **All requests** | 5059 | 0 | 77 | 249 | 302 | 16.9 |

`stress`, 60 seconds for each step:

| Payers | Requests/s | Errors | Median ms | p95 ms | p99 ms | App CPU, of 200% |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 16.6 | 0 | 83 | 243 | 305 | 95% |
| 20 | 27.0 | 0 | 203 | 468 | 533 | 156% |
| 40 | 32.4 | 0 | 949 | 1184 | 1261 | 186% |
| 80 | 32.3 | 0 | 2779 | 3115 | 3351 | 185% |

`contention` completed 69,064 requests without an error. All profiles passed every check after the run.

| Check after `contention` | Expected | Actual |
| --- | ---: | ---: |
| Wires from distinct keys | 11,625 | 11,625 |
| Wires from repeated keys | 2,799 | 2,799 |
| Releases | 11,619 | 11,619 |
| Settlements | 11,614 | 11,614 |
| Returns | 1,160 | 1,160 |
| Available balance of the five accounts | 247,376,042.91 | 247,376,042.91 |

These counts include the warm-up, which the response times leave out.

## Finding: the password check limits throughput

Throughput stops at about 32 requests per second, when the app uses both CPUs. PostgreSQL uses about 2% of one
CPU. Every request type takes about the same time, so the cost does not come from the payment work.

The API uses HTTP Basic, and the service checks the bcrypt password hash on every request. To confirm the cause,
the 40-payer step was repeated with only the bcrypt cost of the demo users changed:

| Bcrypt cost | Requests/s | Median ms | p95 ms | App CPU, of 200% |
| ---: | ---: | ---: | ---: | ---: |
| 10, as shipped | 32.4 | 949 | 1184 | 186% |
| 4, experiment only | 60.9 | 5 | 12 | 26% |

At cost 4, the pauses between requests limit the throughput, not the app.

This does not affect the correctness of payments, and the service has not been changed. Lowering the cost in the product
would weaken the stored passwords. A short-lived token after sign-in would remove the repeated check.

## Limits

- The database starts almost empty. The effect of a large wire history is not measured.
- Five minutes is too short to show a slow memory leak.
- The app and database share two CPUs, so the results do not predict other hardware.

The [planted-fault check](../evidence/phase7-performance-check.md) shows which profiles find a concurrency fault.
