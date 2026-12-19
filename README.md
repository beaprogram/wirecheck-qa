# WireCheck

A wire-transfer simulator for a fictional Canadian bank, built to show how payment software is tested: from database integration and business scenarios to load, release and post-deployment checks.

[![CI](https://github.com/beaprogram/wirecheck-qa/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/beaprogram/wirecheck-qa/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/github/license/beaprogram/wirecheck-qa)](LICENSE)

**[Live demo](https://wirecheck.onrender.com/login)** · **[Allure test report](https://beaprogram.github.io/wirecheck-qa/)** · **[Test summary](docs/qa/test-summary-report.md)**

Sign in to the demo as `maker`, `checker` or `compliance` with the password `WireCheck-Demo-Only!`. It runs on a free tier, so the first visit can take about 90 seconds to wake it. **All accounts, payments, credentials and screening data are synthetic.**

## Why it exists

Payment defects often hide from functional tests: two releases racing on one balance, a retry that pays twice, a watchlisted name with one accent added. WireCheck implements a small but complete wire lifecycle, then uses planted faults to find out which kind of test notices each problem.

## Key results

| Result | Measured | Source |
| --- | --- | --- |
| Automated tests | 95 service, 41 HTTP API, 33 Cucumber and 13 browser tests, plus release, Postman and performance checks, passing in CI | [CI workflow](.github/workflows/ci.yml), [test summary](docs/qa/test-summary-report.md) |
| Race condition | A one-minute contention run failed 475 requests on a planted lost update. Every functional suite passed, and a five-minute load run showed one error in 5,020 requests | [planted-fault evidence](docs/evidence/phase7-performance-check.md) |
| Throughput | A password hash checked on every request capped the API at 32 requests per second. Short-lived tokens cut the median for 40 payers from 949 ms to 3 ms | [WC-D-004](docs/defect-reports/WC-D-004-password-check-limits-throughput.md) |
| Baseline load | 10 payers for 5 minutes: 5,596 requests, no errors, p95 of 17 ms, every balance reconciled | [performance](docs/qa/performance.md#verified-baseline) |
| Defects | 9 recorded and verified fixed. Five, including the only critical one, came from an exploratory session after the scripted suites passed | [defect reports](docs/defect-reports/) |

Performance was measured on one computer, with the load generator, application and database sharing it. The exploratory session was run by an AI agent from a written charter, as the [session notes](docs/exploratory/et-01-session.md) record.

## How a wire moves

```mermaid
stateDiagram-v2
    [*] --> Received
    Received --> Validated
    Validated --> PendingApproval: over 10,000.00
    Validated --> Approved: 10,000.00 or less
    PendingApproval --> Approved: checker approves
    Approved --> Released: checker releases
    Released --> Settled: network accepts
    Settled --> Returned: full return
    Released --> Rejected: network rejects
    PendingApproval --> Rejected: checker rejects
    Returned --> [*]
    Rejected --> [*]
```

Screening runs at intake, before approval and before release. A match moves the wire to a hold, and compliance either clears it to resume or rejects it. [WireStatus.java](wire-service/src/main/java/com/wirecheck/WireStatus.java) defines every allowed transition.

## How it is tested

```mermaid
flowchart LR
    S[Service tests<br/>JUnit and Testcontainers] --> API[API, Cucumber<br/>and browser suites]
    S --> IMG[Build the image]
    IMG --> REL[Release and upgrade checks]
    IMG --> PM[Postman collection]
    IMG --> PERF[JMeter smoke]
    API --> PUB[Publish the tested image]
    REL --> PUB
    PM --> PUB
    PERF --> PUB
    SCAN[Secret scan] --> PUB
    PUB --> DEP[Deploy the demo,<br/>then verify or roll back]
```

## Tech stack

| Area | Technology |
| --- | --- |
| Service | Java 21, Spring Boot 3.5, Spring Security, Spring JDBC, Thymeleaf, OpenAPI |
| Data | PostgreSQL 16, Flyway |
| Test automation | JUnit, Testcontainers, REST Assured, TestNG, Cucumber, Selenium, Postman, JMeter |
| Delivery | GitHub Actions, Jenkins, Docker, Allure, Render |

## Project structure

```text
wire-service/     Spring Boot application, Flyway migrations and service tests
qa-automation/    API, Cucumber, browser and release suites
performance/      JMeter plan and balance reconciliation
postman/          Collection and environment for the main API flow
scripts/          Suite runners that start their own app and database
docs/             Test plan, traceability, defects, evidence and domain notes
```

## Run locally

Use Docker and Docker Compose. Generate a local database password before the first start.

```bash
umask 077
{
  sed '/^POSTGRES_PASSWORD=/d' .env.example
  printf 'POSTGRES_PASSWORD='
  openssl rand -hex 24
} > .env
docker compose up -d --build
curl -fsS http://127.0.0.1:8096/actuator/health
```

Wait for health to report `UP`, then open [login](http://127.0.0.1:8096/login) or [Swagger UI](http://127.0.0.1:8096/swagger-ui/index.html). The API uses a [short-lived access token](#sign-in-to-the-api), and the UI uses a form session with CSRF protection.

| Demo user | Actions |
| --- | --- |
| `maker` | Submit wires and confirm their suspected duplicates. |
| `checker` | Approve large wires, reject eligible wires, and release approved wires. |
| `compliance` | Clear or reject screening holds and submit synthetic ISO reports and returns. |

The three local fixture users share the published demo password `WireCheck-Demo-Only!`. Flyway seeds bcrypt hashes. The database password is separate and stays in the ignored `.env`. Compose binds both ports to loopback.

### Try a transfer

Sign in as the maker and create a domestic wire from **MHB Fixture CAD**. Use synthetic creditor identifiers such as institution `000`, transit `00002`, and account `00009901`. Enter `10000.01` CAD to send it to the approval queue. Sign in as the checker, approve it, release it, and open the XML and activity timeline on the detail page. Use the [message examples](docs/domain/messages.md) to settle and return the wire through the API.

### Sign in to the API

Exchange the username and password for a token, then send the token with each request. It is valid for 15 minutes and carries the user's roles.

```bash
token=$(curl -fsS -H 'Content-Type: application/json' \
  -d '{"username":"checker","password":"WireCheck-Demo-Only!"}' \
  http://127.0.0.1:8096/api/auth/token | jq -r .accessToken)
curl -fsS -H "Authorization: Bearer $token" \
  'http://127.0.0.1:8096/api/v1/wires?status=RELEASED&page=0'
docker compose down
```

HTTP Basic still works on the API but is deprecated, because it checks the password hash on every request. Tokens are signed with a random key that changes when the app restarts. Set `WIRECHECK_TOKEN_KEY` to at least 32 characters to keep tokens valid across restarts or share them between instances. A role change takes effect when the current token expires.

Compose keeps the database volume when stopped. With Colima instead of Docker Desktop, set these before the Maven tests so Testcontainers can find the engine:

```bash
export DOCKER_HOST="unix://$HOME/.colima/default/docker.sock"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
export TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1
```

## Verify with Maven

Use Java 21 and a running Docker engine. The wrapper pins Maven and verifies its distribution checksum. The PostgreSQL integration suite starts and removes its own database container. Docker alone is sufficient for the test run.

```bash
./mvnw -B clean verify
```

The Spring Boot parent pins the managed Spring, JDBC, Flyway, JUnit, AssertJ, and Mockito dependencies. The POM also pins Springdoc OpenAPI and Testcontainers. Docker build and runtime images are pinned by digest.

To run the separate HTTP tests, use the [API automation instructions](docs/qa/api-automation.md).
The [business scenarios](docs/qa/bdd-scenarios.md) describe the payment rules in Gherkin and run the same way.
The [browser suite](docs/qa/ui-automation.md) runs the operator pages in headless Chrome.
The runner provisions its own disposable app and PostgreSQL database.
The [release checks](docs/qa/release-testing.md) test the Docker image itself, including startup order, an upgrade, and post-application tests.
The [performance runs](docs/qa/performance.md) load that image with JMeter and then reconcile every balance.
The [Postman collection](docs/qa/ci-cd.md#postman-collection) covers the main API flow by hand or with Newman.

## Continuous integration

GitHub Actions runs every suite for each pull request, and Jenkins runs the full regression every night. From `main`,
the workflow publishes the [Allure report](https://beaprogram.github.io/wirecheck-qa/) and the Docker image. It also
deploys that image to the [hosted demo](https://wirecheck.onrender.com) on Render. Read-only post-application tests then check it, and a failure returns the demo to
the previous good image. See the
[CI and deployment guide](docs/qa/ci-cd.md) for the jobs and the Render setup.

The hosted demo uses the Render free tier:

- The app sleeps after 15 idle minutes. The next visitor waits about 90 seconds for it to start.
- The demo data resets every night at 08:17 UTC. Wires and balance changes from visitors are removed.
- The 23:00 settlement job runs only while the app is awake, and its files are lost when the app restarts.
- The free database expires after 30 days. To reseed it, delete `wirecheck-db` in Render, choose **Manual Sync** in the Blueprint,
  and run `gh workflow run ci.yml --ref main`. Flyway loads the demo data again. See the [full steps](docs/qa/ci-cd.md#renew-the-database-every-30-days).

## Processing and scope

- A wire over `10000.00` needs an independent checker. Smaller wires can be approved automatically. Approval moves funds from available to reserved. Release consumes the reservation. A simulated rejection after release or a full return restores the debtor balance once.
- PostgreSQL serializes submissions sharing a key and serializes duplicate checks for each debtor account. Each state update checks the stored version. The wire, balance changes, and append-only events commit together.
- The same maker and normalized request receive the same wire on key replay. A different body on an existing key returns a conflict. The duplicate check covers the same debtor, destination, amount, and currency in the preceding 24 hours. Changing the wire purpose leaves that duplicate key unchanged.
- Screening runs at intake, before checker approval, and before release. Names are compared after removing case, accents, character forms, punctuation, and spacing. A name with an extra word, such as a company suffix, is not caught. Compliance clearance resumes normal processing. A checker must still approve a large wire and release approved wires. The duplicate flag has its own confirmation, independent of screening.
- WireCheck supports CAD and USD accounts with same-currency wires. The simulated operating calendar uses federal holidays and MHB's observed dates for 2026 and 2027. The clock applies the 16:00 Halifax cutoff using local time. A wire released after its value date moves to the current one, and the audit trail records the change.
- A nightly job writes a fixed-width [settlement file](docs/domain/settlement-file.md) for each business date. The layout is a [COBOL copybook](wire-service/src/main/resources/copybook/WIRESETL.cpy).
- The XML is modelled on ISO 20022 for teaching. The service uses its own message namespaces and schemas. It simulates a bank and operates without a real payment network.

[Test plan](docs/qa/test-plan.md) · [Test summary report](docs/qa/test-summary-report.md) · [Traceability matrix](docs/qa/traceability-matrix.md) · [Exploratory testing](docs/exploratory/) · [CI and deployment](docs/qa/ci-cd.md) · [Defect reports](docs/defect-reports/) · [Wire transfer domain brief](docs/domain/wire-transfers.md) · [Teaching message examples](docs/domain/messages.md) · [Settlement file](docs/domain/settlement-file.md) · [MIT license](LICENSE)
