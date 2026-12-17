# Phase 8 pipeline check

This check records what the [two pipelines](../qa/ci-cd.md) ran and what they caught. Both ran commit `5b16ee6` from `main` on
2026-12-17.

## Results

| Check | GitHub Actions | Jenkins |
| --- | --- | --- |
| Secret scan | 54 commits, none found | 54 commits, none found |
| Service tests | 84 of 84 passed | 84 of 84 passed |
| Smoke | 3 of 3 passed | 3 of 3 passed |
| API | 41 of 41 passed | 41 of 41 passed |
| Cucumber scenarios | 31 of 31 passed | 31 of 31 passed |
| Browser, local Chrome | 13 of 13 passed | 13 of 13 passed |
| Browser, Selenium container | 13 of 13 passed | 13 of 13 passed |
| Release: end to end | 3 of 3 passed | 3 of 3 passed |
| Release: PAT, before and after the upgrade | 8 of 8 passed, twice. No table changed. | 8 of 8 passed, twice. No table changed. |
| Release: settlement job | 1 of 1 passed | 1 of 1 passed |
| Release: demo reset | Equals the seed | Equals the seed |
| Postman collection | 24 requests, 48 of 48 assertions passed | 24 requests, 48 of 48 assertions passed |
| Performance | `smoke`: 252 requests, no errors, balances match | `load`: 5,562 requests, no errors, balances match |

The [GitHub run](https://github.com/beaprogram/wirecheck-qa/actions/runs/50154029271) also published the
[Allure report](https://beaprogram.github.io/wirecheck-qa/) with 97 tests and the image
`ghcr.io/beaprogram/wirecheck-qa:5b16ee6d69dee65fd169cf88aebc8d806317c08d`. The deployment was skipped, because Render was not set up.

The Jenkins build was the first build of a new job. It took 9 minutes 19 seconds, and 5 minutes of that were the load:

| Speed limit | Actual |
| --- | --- |
| p95 under 500 ms | 15 ms |
| Median under 200 ms | 6 ms |
| At least 15 requests per second | 18.5 requests per second |

It used Jenkins 2.580.3 with the Pipeline, Git, and JUnit plugins. The controller was also the agent, on macOS.

## Problems found in the pipelines

The first three passed or looked complete, and were found by reading the output instead of the status.

| Problem | Cause | Fix |
| --- | --- | --- |
| The Allure job passed without showing any totals. | It read a file that this Allure version does not write, and a pipe hid the error. | Read the right file, and run every step with `pipefail`. |
| The first Jenkins build ran the `smoke` profile instead of `load`, so no speed limit was checked. | A new job's first build has no parameter variables in the shell, and the script falls back to `smoke`. | Read the value from `params`. The build above confirms it on a new job. |
| The secret scan reported no leaks after reading 0 commits. | The repository folder was empty inside the container. | Copy the repository in, and fail if commits were left out. |
| The API job of the [next run](https://github.com/beaprogram/wirecheck-qa/actions/runs/50142792158) failed before any test started. | Maven Central refused downloads with HTTP 429. The saved Maven cache was incomplete, and a short plugin name caused ten extra lookups. | The first job fills the cache for the others, and the script uses the full plugin name. With that cache, the `full` and `ui` runs pass with Maven offline. |
| The Allure report of that run showed 26 tests, all passed, although the API results were missing. | The report used whatever results it found. | The report job fails when a suite has no results, and such a report is not published. |
| Maven Central refused downloads again, after a change to the workflow file. | The cache key includes that file, so the change started from an empty cache. | A changed key now starts from the newest earlier cache. |
| Every image build downloaded from Maven Central, although an earlier layer was meant to hold the dependencies. | `dependency:go-offline` left out some of them. The real build ran online and hid the gap. | The layer now also runs an empty build, and the real build runs offline. |

## Live deployment on Render

All runs used `https://wirecheck.onrender.com` on the free tier on 2026-12-17. Times are UTC.

| Run | What happened | Live afterwards |
| --- | --- | --- |
| [Deploy `a7f4fb3`](https://github.com/beaprogram/wirecheck-qa/actions/runs/50167218806) | The first attempt could not start, because the `render` environment did not exist. After it was created, PAT passed 8 of 8. The app already ran this commit from the Blueprint setup. | `a7f4fb3` |
| [Deploy `e4ec6aa`](https://github.com/beaprogram/wirecheck-qa/actions/runs/50168652087) | Running after 65 s, PAT 8 of 8 passed. Median 127 ms and p95 153 ms for 20 wire lists. | `e4ec6aa` |
| [Forced PAT failure on `e4ec6aa`](https://github.com/beaprogram/wirecheck-qa/actions/runs/50170188149) | PAT failed 1 of 8. The workflow deployed `a7f4fb3`, which ran after 118 s and passed PAT 8 of 8. The run failed, and GitHub marked the deployment as failed. | `a7f4fb3` |
| [Nightly reset, started by hand](https://github.com/beaprogram/wirecheck-qa/actions/runs/50171873715) | A visitor wire of 10.00 CAD was created first. The reset removed it and restored the seeded balances. | `a7f4fb3` |

The forced failure ended with this output:

```text
INFO  Rehearsal: PAT will ask for migration 9999, which does not exist
INFO  Deploying ghcr.io/beaprogram/wirecheck-qa:e4ec6aadbc0986f60cb8a69a7eaceb3428a462e2
[ERROR]   WirePatTest.hasEveryMigrationOfTheRevision:53 Flyway version is 3, but this release needs at least 9999 expected [true] but found [false]
[ERROR] Tests run: 8, Failures: 1, Errors: 0, Skipped: 0
FAIL  PAT
INFO  ghcr.io/beaprogram/wirecheck-qa:e4ec6aadbc0986f60cb8a69a7eaceb3428a462e2 failed. Rolling back to ghcr.io/beaprogram/wirecheck-qa:a7f4fb370c37d380559e5badc933b69ca69a621e
INFO  Deploying ghcr.io/beaprogram/wirecheck-qa:a7f4fb370c37d380559e5badc933b69ca69a621e
PASS  https://wirecheck.onrender.com runs a7f4fb370c37d380559e5badc933b69ca69a621e after 118 s
PASS  PAT: Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
FAIL  ghcr.io/beaprogram/wirecheck-qa:e4ec6aadbc0986f60cb8a69a7eaceb3428a462e2 failed. Rolled back to ghcr.io/beaprogram/wirecheck-qa:a7f4fb370c37d380559e5badc933b69ca69a621e, which is live and passed PAT.
```

The forced run deployed a commit that was already live. PAT found that revision after 0 s, so it checked the instance that
was already running, not the new one. Both run the same image, so the result is the same. For a new commit, PAT waits until
the new instance answers.

## Rollback rehearsal

`deploy-hosted.sh` ran on 2026-12-17 against a local stand-in for the Render deploy hook. The stand-in replaced the app container with
the requested tag and kept one PostgreSQL database. Commit `09379c1` was the earlier tag, and `969d45a` was the new one.

| Case | Result | Live afterwards |
| --- | --- | --- |
| First deployment with a forced PAT failure | Failed. The message says that nothing was rolled back. | `09379c1` |
| Deploy `09379c1` | PAT 8 of 8 passed | `09379c1` |
| Deploy `969d45a` | PAT 8 of 8 passed | `969d45a` |
| Deploy `969d45a` with a forced PAT failure | PAT failed 1 of 8. Rolled back, PAT 8 of 8 passed, and the run failed. | `09379c1` |
| Deploy a tag that does not exist | Not ready in time. Rolled back, PAT 8 of 8 passed, and the run failed. | `09379c1` |
| Create a wire as a visitor, then reset | No wires left, and all balances match the seed | `09379c1` |

The forced failure ended with this message:

```text
FAIL  ghcr.io/beaprogram/wirecheck-qa:969d45a4741febde2e6893f18d8e0db0acbeece6 failed. Rolled back to ghcr.io/beaprogram/wirecheck-qa:09379c1a9b2b1f68dcd9805d154fa5cce29cfb1d, which is live and passed PAT.
```

The PAT password, the reset password, and the hook key did not appear in any saved file.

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
