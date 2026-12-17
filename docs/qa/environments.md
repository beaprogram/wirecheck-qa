# WireCheck test environments

| Environment | Baseline | What runs here |
| --- | --- | --- |
| Local Maven | Java 21, Maven wrapper 3.9.16, Spring Boot 3.5.16, Flyway 11.7.2, Testcontainers 2.0.5 and PostgreSQL 16.16. | JUnit unit tests and Spring Boot integration tests. Docker is required for the PostgreSQL container. Maven starts the application inside the integration test process. |
| Local Compose | Pinned Java 21 and PostgreSQL 16 images from the repository's Dockerfile and Compose configuration. The SSD checkout exposes the app at `127.0.0.1:8096` and PostgreSQL at `127.0.0.1:55439`. | Manual browser and HTTP checks. The [HTTP suite](api-automation.md), [BDD scenarios](bdd-scenarios.md), and [browser suite](ui-automation.md) run against their own disposable instances. The [release checks](release-testing.md) build and run the shipped image in their own Compose project. The [performance runs](performance.md) do the same and also need JMeter 5.6.3. The browser suite also needs Google Chrome. Use separate run instances for destructive or load scenarios. |
| Hosted CI | GitHub Actions on Ubuntu 24.04 with Java 21, the Maven wrapper, Docker, and headless Chrome. Each job has its own runner and disposable databases. Selenium Manager fetches the matching driver. | Every suite for each pull request and each commit on `main`. The [workflow guide](ci-cd.md#github-actions) lists the jobs. |
| Scheduled Jenkins | An agent with Java 21, Docker with Compose, Chrome, `jq`, Node.js, and JMeter 5.6.3. The [pipeline evidence](../evidence/phase8-ci-check.md) records the versions that were used. | Nightly regression and the `load` profile with its speed limits. See the [setup](ci-cd.md#jenkins). |
| Hosted deployment | The Render free tier, with the Docker image and a PostgreSQL database. It is described in `render.yaml` and waits for the [Render setup](ci-cd.md#set-up-render). Identify the exact app revision, URL, database migration version, and demo data reset policy before running checks. | Read-only PAT and the nightly reset only. Skip load, test clock controls, and fixture provisioning against deployed demo URLs. |

## Configuration and execution

Run these commands from the repository root. Set Java 21 using the path on
the local machine. The example Docker socket is specific to the SSD checkout's
WireCheck Colima profile. For another configured Docker engine, use its active
context and leave these Colima overrides unset.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
export COLIMA_HOME="$PWD/.local/c"
colima start wc --activate=false
export DOCKER_HOST="unix://$COLIMA_HOME/wc/docker.sock"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
export TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1

./mvnw -B clean verify
docker compose config --quiet
curl -fsS http://127.0.0.1:8096/actuator/health
```

The health command assumes the Compose app is running. Use the [local run
instructions](../../README.md#run-locally) to start it.

| Input | Usage |
| --- | --- |
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_PORT`, `WIRECHECK_PORT` | Compose inputs from the local `.env` or workflow environment. Use a unique password and unused ports on an isolated test stack. |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Override runtime database connection settings. Testcontainers provides independent connection values through Spring test properties. |
| `BASE_URL` | External suite setting. Use the app origin with the scheme and port, for example `http://127.0.0.1:8096`. Append `/api/v1` in the API client and use browser routes for the UI. |
| `WIRECHECK_MAKER_USERNAME` and `WIRECHECK_MAKER_PASSWORD`, with corresponding checker and compliance pairs | External suite credential inputs. Use local demo fixtures for local runs and secret settings for unattended runs. |
| `WIRECHECK_REVISION` | Optional Compose build input. The image reports it at `/actuator/info`, and PAT compares it with `pat.revision`. |
| `WIRECHECK_TOKEN_KEY` | Optional key of at least 32 characters that signs API tokens. Without it, the app makes a random key at each start. |
| `WIRECHECK_PAT_PASSWORD_HASH`, `WIRECHECK_RESET_PASSWORD_HASH` | Optional bcrypt hashes for the [machine users](ci-cd.md#users-of-the-hosted-demo) of a hosted demo. Without a hash, the user does not exist. |
| `WIRECHECK_PAT_PASSWORD`, `WIRECHECK_RESET_PASSWORD` | Passwords that the PAT and reset scripts use. They are GitHub secrets, and the app never receives them. |
| `WIRECHECK_SETTLEMENT_CRON`, `WIRECHECK_SETTLEMENT_DIRECTORY` | Optional schedule and location for the [settlement file](../domain/settlement-file.md#when-files-are-written). |
| `WIRECHECK_QA_KEY` | Key for the QA fixture routes. The API, BDD, and browser suites need it. The end-to-end and PAT suites do not use it. |

Before a run, check the target revision, `/actuator/health`, authentication,
current migration level, starting test balances, and the intended time
zone or pinned clock. For CI and PAT, record the runner, browser where
applicable, app image or revision, and exact command. Keep logs and reports
with the run. The [release plan](test-plan.md) tracks when the external
automation and hosting evidence become available.
