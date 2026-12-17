# Phase 8 pipeline check

This check records what the [two pipelines](../qa/ci-cd.md) ran and what they caught. Both ran commit `5fc89fd` on
2026-12-17.

## Results

| Check | GitHub Actions | Jenkins |
| --- | --- | --- |
| Secret scan | 43 commits, none found | 43 commits, none found |
| Service tests | 79 of 79 passed | 79 of 79 passed |
| Smoke | 3 of 3 passed | 3 of 3 passed |
| API | 40 of 40 passed | 40 of 40 passed |
| Cucumber scenarios | 31 of 31 passed | 31 of 31 passed |
| Browser, local Chrome | 13 of 13 passed | 13 of 13 passed |
| Browser, Selenium container | 13 of 13 passed | Not part of the nightly run |
| Release: end to end | 2 of 2 passed | 2 of 2 passed |
| Release: PAT, before and after the upgrade | 7 of 7 passed, twice | 7 of 7 passed, twice |
| Release: settlement job | 1 of 1 passed | 1 of 1 passed |
| Postman collection | 24 requests, 48 of 48 assertions passed | 24 requests, 48 of 48 assertions passed |
| Performance | `smoke`: 256 requests, no errors, balances match | `load`: 5,593 requests, no errors, balances match |

The [GitHub run](https://github.com/beaprogram/wirecheck-qa/actions/runs/50141012221) has the logs and artifacts.
Its Allure report has 94 tests, all passed, and 23 repeat runs. The jobs that need `main` were skipped.

The Jenkins build was the first build of a new job. It took 8 minutes 24 seconds, and 5 minutes of that were the load:

| Speed limit | Actual |
| --- | --- |
| p95 under 500 ms | 15 ms |
| Median under 200 ms | 6 ms |
| At least 15 requests per second | 18.6 requests per second |

It used Jenkins 2.580.3 with Pipeline 608.v67378e9d3db_1, Git 5.11.1, and JUnit 1458.1460.vd53b_087eeb_2c. The
controller was also the agent, on macOS.

## Problems found in the pipelines

The first three passed or looked complete, and were found by reading the output instead of the status.

| Problem | Cause | Fix |
| --- | --- | --- |
| The Allure job passed without showing any totals. | It read a file that this Allure version does not write, and a pipe hid the error. | Read the right file, and run every step with `pipefail`. |
| The first Jenkins build ran the `smoke` profile instead of `load`, so no speed limit was checked. | A new job's first build has no parameter variables in the shell, and the script falls back to `smoke`. | Read the value from `params`. The build above confirms it on a new job. |
| The secret scan reported no leaks after reading 0 commits. | The repository folder was empty inside the container. | Copy the repository in, and fail if commits were left out. |
| The API job of the [next run](https://github.com/beaprogram/wirecheck-qa/actions/runs/50142792158) failed before any test started. | Maven Central refused downloads with HTTP 429. The saved Maven cache was incomplete, and a short plugin name caused ten extra lookups. | The first job fills the cache for the others, and the script uses the full plugin name. With that cache, the `full` and `ui` runs pass with Maven offline. |
| The Allure report of that run showed 26 tests, all passed, although the API results were missing. | The report used whatever results it found. | The report job fails when a suite has no results, and such a report is not published. |

## Secret scan

Keys were planted in a copy of the repository. The scan found them, also after a later commit had removed them.

## Hosted check under free tier limits

The app ran in a local container with 512 MB of memory and 0.1 CPU.

| Item | Result |
| --- | --- |
| Startup with default Java options | 210 s |
| Startup with the options in `render.yaml` | 91 to 95 s |
| Memory in use | 176 to 208 MB |
| `run-hosted-pat.sh` with the deployed revision | 7 of 7 passed |
| `run-hosted-pat.sh` with another revision | Failed, as it should |
| 20 wire lists | Median 38 ms, p95 86 ms |

This shows that the gate works and that the app fits the limits. It is not a run against Render, which has not happened yet.
