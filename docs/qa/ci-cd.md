# Continuous integration and deployment

GitHub Actions checks every pull request and every commit on `main`. From `main`, it also publishes the test
report and deploys the tested image to a hosted demo. Jenkins runs the full regression every night.

## GitHub Actions

The [workflow](../../.github/workflows/ci.yml) starts with the build, the service tests, and the smoke group. If one
of them fails, no other suite starts. The secret scan runs on its own.

| Job | What it runs | Where |
| --- | --- | --- |
| Secret scan | [gitleaks](#secret-scan) over the full history | Every run |
| Build, service tests, and smoke | `./mvnw -B clean verify`, then the `smoke` group | Every run |
| API and scenarios | The [API suite](api-automation.md) and the [Cucumber scenarios](bdd-scenarios.md) | Every run |
| Browser | The [Selenium suite](ui-automation.md), once with local Chrome and once with the Selenium container | Every run |
| Release checks | The [release checks](release-testing.md), with an upgrade from the latest tag | Every run |
| Postman collection | The [collection](#postman-collection) against the shipped image | Every run |
| Performance smoke | The [`smoke` profile](performance.md), without speed limits | Every run |
| Allure report | One [report](#test-report) from the API, scenario, browser, and release results | Every run |
| Publish the report | GitHub Pages | `main` only |
| Publish the image | `ghcr.io/beaprogram/wirecheck-qa`, tagged with the commit and `main` | `main` only, when every suite and the secret scan pass |
| Deploy to Render and run PAT | The [hosted demo](#hosted-demo) | `main` only, after the Render setup |

Shared runners do not have a steady speed, so this workflow checks errors and balances after a load but not
response times. The speed limits apply to the `load` profile on Jenkins.

Each job keeps its logs and results as an artifact. Actions are pinned to a commit, and only the jobs that publish
something can write to GitHub.

## Test report

The [latest report from `main`](https://beaprogram.github.io/wirecheck-qa/) includes failed tests. If a suite has
no results at all, the job fails and the last complete report stays online. Each pull request keeps its own report as the `allure-report` artifact.

Allure counts a test that runs twice as one test with a retry, although WireCheck never retries a failed test. The
repeats are the smoke group, the second browser mode, and PAT after the upgrade. The main view shows the latest
result of each test, so check the job status to see which run failed.

The service tests, Newman, and JMeter have their own results in the artifacts.

## Postman collection

The [collection](../../postman/wirecheck.postman_collection.json) has 24 requests. They sign in, move wires through
approval, release, settlement, and return, and check the main error responses. To use it in Postman, import it with
the [local environment](../../postman/local.postman_environment.json) and run it from top to bottom. Later requests
use values saved by earlier ones.

The script runs the same collection with Newman. It needs Docker and Node.js, and starts its own copy of the app:

```bash
./scripts/run-postman-tests.sh
BASE_URL=http://127.0.0.1:8096 ./scripts/run-postman-tests.sh   # use an app that is already running
```

## Secret scan

```bash
./scripts/run-secret-scan.sh
```

The script runs gitleaks over all commits, including files that were deleted later. It fails if the scan left out
commits. The [configuration](../../.gitleaks.toml) allows one value: the published password of the three demo users.

## Hosted demo

`main` deploys to the free tier of Render. [render.yaml](../../render.yaml) describes the web service and the
PostgreSQL database.

1. GitHub Actions pushes the image after every suite has passed.
2. It calls the Render deploy hook with the tag of that commit.
3. [run-hosted-pat.sh](../../scripts/run-hosted-pat.sh) waits up to 20 minutes for health to be `UP` and for
   `/actuator/info` to report that commit. This covers a cold start.
4. The [PAT suite](release-testing.md#post-application-testing) runs once, with a 60-second limit for each browser
   step. Nothing is retried, so one failed check fails the deployment job.
5. The script reports the median and p95 response time. They do not affect the result.

The gate reports a bad deployment, but it does not roll back. To go back, deploy the previous commit's image tag
in the Render dashboard.

### Set up Render

The deployment job is skipped until step 4 is done.

1. Run the workflow on `main` once, so that the image exists. In the GitHub package settings, make
   `wirecheck-qa` public. Render can then pull it without credentials.
2. In Render, create a Blueprint from this repository. It creates both services on the free plan.
3. Copy the deploy hook URL from the settings of the `wirecheck` service. It works like a password, so store it as a
   secret:

   ```bash
   gh secret set RENDER_DEPLOY_HOOK_URL
   ```

4. Save the public address of the service, then start the workflow again:

   ```bash
   gh variable set RENDER_URL --body https://YOUR-SERVICE.onrender.com
   gh workflow run ci.yml --ref main
   ```

### Free tier limits

Render can change these limits. They were read from its [documentation](https://render.com/docs/free) on 2026-12-17.

| Limit | Effect on WireCheck |
| --- | --- |
| The service sleeps after 15 minutes without traffic. | The first request wakes it. With the same CPU and memory limits on a local computer, the app took 91 to 95 seconds to start. |
| A sleeping app runs no scheduled jobs. | The 23:00 settlement job runs only if the app is awake. The next run writes the files that were missed. |
| The disk is cleared at each restart or deployment. | Settlement files are lost. Wires and balances stay in the database. |
| The free database expires 30 days after it is created and has no backups. | Delete it and sync the Blueprint again every month. Flyway creates the tables and the demo data. |
| 512 MB of memory and a small share of a CPU | The demo is not a target for performance runs. |
| 750 instance hours a month for each workspace | This is enough for one service. |

The demo users and their password are public, so anyone can change the data. A visitor who moves money while PAT runs
can make its balance check fail. All data is synthetic.

## Jenkins

The [Jenkinsfile](../../Jenkinsfile) runs between 02:00 and 03:00 in the controller's time zone. It repeats the secret
scan, service tests, smoke, API, scenario, local browser, release, and Postman checks. It ends with the `load`
performance profile and its [speed limits](performance.md#gates). The limits were measured on the reference computer,
so choose another profile with the `PERFORMANCE_PROFILE` parameter on a slower agent.

To set it up:

1. Use an agent with Java 21, Docker with Compose, Chrome, `jq`, Node.js, and JMeter 5.6.3.
2. Install the Pipeline, Git, and JUnit plugins.
3. Create a Pipeline job that reads `Jenkinsfile` from this repository on `main`. Run it once by hand so that Jenkins
   registers the schedule.

The pipeline stops at the first stage that fails. It always saves the JUnit results and logs, and keeps the last 14 builds.

## Limits

- The jobs that run only on `main` have not run yet. Neither the report page, the image, nor the hosted demo exists until
  this phase is merged and Render is set up. The hosted check was run against a local container with the free tier's
  CPU and memory limits.
- The Docker builds in the release, Postman, and performance jobs download their Maven dependencies each time. If Maven Central
  limits the runner, the job fails before its tests start. Start the job again in that case.
- Jenkins has run on one computer, with the controller and the agent together. No permanent controller exists, so the
  nightly schedule is configured but has not started a build by itself.

The [pipeline evidence](../evidence/phase8-ci-check.md) has the measured results.
