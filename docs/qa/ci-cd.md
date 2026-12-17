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
| Build the image | The current image and the image of the latest release. The next three jobs and the deployment use these images. | Every run |
| Release checks | The [release checks](release-testing.md), with an upgrade from the latest tag | Every run |
| Postman collection | The [collection](#postman-collection) against the shipped image | Every run |
| Performance smoke | The [`smoke` profile](performance.md), without speed limits | Every run |
| Allure report | One [report](#test-report) from the API, scenario, browser, and release results | Every run |
| Publish the report | GitHub Pages | `main` only |
| Publish the image | The tested image, as `ghcr.io/beaprogram/wirecheck-qa:COMMIT` | `main` only, when every suite and the secret scan pass |
| Deploy to Render and run PAT | The [hosted demo](#hosted-demo) | `main` only, after the Render setup |

Shared runners do not have a steady speed, so this workflow checks errors and balances after a load but not
response times. The speed limits apply to the `load` profile on Jenkins.

The Docker build has one layer with every Maven dependency, and the build after it runs offline. The workflow caches the
layers, so it needs Maven Central for the image only when a `pom.xml` changes.

A separate [workflow](../../.github/workflows/demo-reset.yml) [resets the hosted demo](#nightly-reset) every night.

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

1. GitHub Actions publishes the tested image under its full commit ID. That tag never moves.
2. [deploy-hosted.sh](../../scripts/deploy-hosted.sh) calls the Render deploy hook with that tag.
3. [run-hosted-pat.sh](../../scripts/run-hosted-pat.sh) waits up to 20 minutes for health to be `UP` and for
   `/actuator/info` to report that commit. This covers a cold start.
4. The read-only [PAT suite](release-testing.md#post-application-testing) runs once. Nothing is retried. One failed or
   skipped check fails the deployment.
5. The script reports the median and p95 response time. They do not affect the result.

When PAT passes, the workflow also moves the `stable` tag to this image. Render uses `stable` when it redeploys by itself,
for example after a change to its settings.

### Rollback

When the new tag does not start or PAT fails, the workflow deploys the previous good tag through the same hook. It then
runs PAT from that earlier commit. The run always ends as failed, and its message names both tags:

```text
FAIL  ghcr.io/beaprogram/wirecheck-qa:NEW failed. Rolled back to ghcr.io/beaprogram/wirecheck-qa:PREVIOUS, which is live and passed PAT.
```

The previous good tag comes from the GitHub deployment history, where only a run with a passed PAT counts as successful.
The database is not rolled back. An older app can run on a newer schema only if the newer migrations keep what it needs, so
[MigrationOrderTest](../../wire-service/src/test/java/com/wirecheck/MigrationOrderTest.java) and review must keep them compatible.

To rehearse a rollback, run the workflow with a forced failure. PAT then asks for a migration that does not exist:

```bash
gh workflow run ci.yml --ref main -f force_pat_failure=true
```

Start the workflow again without the option to bring the new tag back.

### Users of the hosted demo

| User | Role | Password |
| --- | --- | --- |
| `maker`, `checker`, `compliance` | Their own roles, for visitors | Published in the README |
| `pat` | `VIEWER`, which can read and nothing else | GitHub secret `WIRECHECK_PAT_PASSWORD` |
| `demo-reset` | `OPERATOR`, which can read and reset the demo | GitHub secret `WIRECHECK_RESET_PASSWORD` |

Render receives only bcrypt hashes for the last two. The app creates these users when it starts and removes them when their
hash is missing, so a local installation does not have them.

### Nightly reset

A [scheduled workflow](../../.github/workflows/demo-reset.yml) starts at 08:17 UTC, after the 23:00 settlement job in Halifax.
It wakes the app and calls `POST /api/v1/demo-reset`. One transaction empties every table and loads the seed again, so visitors
see either the old data or the seed. Settlement files are deleted too. The script then checks with the `pat` user that
no wires are left and that the four accounts have their seeded balances.

The route exists only when the reset hash is set. To reset the demo at another time:

```bash
gh workflow run demo-reset.yml
```

GitHub can start a scheduled workflow late, and it turns the schedule off after 60 days without activity in a public repository.

### Set up Render

The deployment and the reset are skipped until step 5 is done.

1. Run the workflow on `main` once, so that the image exists. Check in the GitHub package settings that
   `wirecheck-qa` is public. Render can then pull it without credentials.
2. Choose a password for each machine user, store it as a secret, and print its hash:

   ```bash
   for name in PAT RESET; do
     password=$(openssl rand -hex 24)
     printf '%s' "$password" | gh secret set "WIRECHECK_${name}_PASSWORD"
     printf 'WIRECHECK_%s_PASSWORD_HASH=' "$name"
     printf '%s' "$password" | htpasswd -niBC 10 user | sed -n 's/^user://p'
   done
   ```

3. In Render, create a Blueprint from this repository. It creates both services on the free plan and asks for the two
   hashes. In the Blueprint settings, set **Auto Sync** to **No**, so that only the workflow deploys.
4. Copy the deploy hook URL from the settings of the `wirecheck` service. It works like a password, so store it as a
   secret:

   ```bash
   gh secret set RENDER_DEPLOY_HOOK_URL
   ```

5. Create the GitHub environment that records the deployments. Save the public address of the service, then start the
   workflow again:

   ```bash
   gh api -X PUT repos/{owner}/{repo}/environments/render
   gh variable set RENDER_URL --body https://YOUR-SERVICE.onrender.com
   gh workflow run ci.yml --ref main
   ```

To change a machine password, repeat step 2 for that user and replace the hash in the Render environment settings.

### Renew the database every 30 days

A free database stops working 30 days after it was created. Render deletes it after 14 more days.

1. Delete `wirecheck-db` in the Render dashboard.
2. Open the Blueprint and choose **Manual Sync**. Render creates an empty database and connects the service to it.
3. Run `gh workflow run ci.yml --ref main`. When the app starts, Flyway creates the tables and loads the demo data, and the
   app adds the two machine users. PAT then checks the result.

### Free tier limits

Render can change these limits. They were read from its [documentation](https://render.com/docs/free) on 2026-12-17.

| Limit | Effect on WireCheck |
| --- | --- |
| The service sleeps after 15 minutes without traffic. | The first request wakes it. With the same CPU and memory limits on a local computer, the app took 91 to 95 seconds to start. |
| A sleeping app runs no scheduled jobs. | The 23:00 settlement job runs only if the app is awake. |
| The disk is cleared at each restart or deployment. | Settlement files are lost. Wires and balances stay in the database until the nightly reset. |
| The free database expires 30 days after it is created and has no backups. | [Renew it](#renew-the-database-every-30-days) every month. |
| 512 MB of memory and a small share of a CPU | The demo is not a target for performance runs. |
| 750 instance hours a month for each workspace | This is enough for one service. |

The demo users and their password are public, so anyone can move synthetic money. PAT does not read balances or wires
that a visitor can change, and the nightly reset removes what visitors leave behind.

## Jenkins

The [Jenkinsfile](../../Jenkinsfile) runs between 02:00 and 03:00 in the controller's time zone. It repeats the secret
scan, service tests, smoke, API, scenario, release, and Postman checks, and runs the browser suite both with local Chrome and
in the Selenium container. It ends with the `load`
performance profile and its [speed limits](performance.md#gates). The limits were measured on the reference computer,
so choose another profile with the `PERFORMANCE_PROFILE` parameter on a slower agent.

To set it up:

1. Use an agent with Java 21, Docker with Compose, Chrome, `jq`, `htpasswd`, Node.js, and JMeter 5.6.3.
2. Install the Pipeline, Git, and JUnit plugins.
3. Create a Pipeline job that reads `Jenkinsfile` from this repository on `main`. Run it once by hand so that Jenkins
   registers the schedule.

The pipeline stops at the first stage that fails. It always saves the JUnit results and logs, and keeps the last 14 builds.

## Limits

- PAT cannot tell two instances of the same commit apart. When a run deploys the commit that is already live, PAT may check
  the instance that was running before.
- After a rollback, the `stable` tag still names the failed image if that image passed PAT earlier. Render would use it only
  when it redeploys by itself, before the next successful deployment.
- Jenkins has run on one computer, with the controller and the agent together. No permanent controller exists, so the
  nightly schedule is configured but has not started a build by itself.

The [pipeline evidence](../evidence/phase8-ci-check.md) has the measured results.
