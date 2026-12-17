# Release testing

These checks run against the Docker image that would ship, with its seeded
synthetic data and no QA fixture routes. They cover complete wire journeys,
payment messages, the scheduled settlement file, deployment order, an upgrade, and post-application testing (PAT).

## Run the release checks

Install Google Chrome, `jq`, and `htpasswd`, prepare Java 21 and Docker as described in the
[environment setup](environments.md#configuration-and-execution), then run:

```bash
./scripts/run-release-tests.sh
./scripts/run-release-tests.sh -Dbrowser.mode=remote
```

The second command uses the [Selenium container](ui-automation.md#use-the-selenium-container)
instead of Chrome on the host.

The script builds the current image and a baseline image, then runs the checks in its
own Compose project with random ports. It removes the containers and database at
the end. Logs, reports, payment messages, settlement files, and upgrade snapshots stay in
`.local/release.RUN`. The `wirecheck-release` images stay in Docker so that the next
run builds faster.

The upgrade starts from the latest `v*` tag before the current commit, so a tagged release
is tested against the release before it. Fetch the tags first in a new clone. Set `BASELINE` to a
tag or commit to use a different starting point:

```bash
BASELINE=110d46e ./scripts/run-release-tests.sh
```

The revision has the suffix `-modified` when the service, root POM, Dockerfile, or Compose
file has uncommitted changes.

## Deployment order

The script stops at the first failed step.

| Step | Check | Case |
| ---: | --- | --- |
| 1 | The app exits with an error when the database is not available. | WC-41 |
| 2 | An empty database receives every migration in version order, and the app reports healthy. | WC-41 |
| 3 | The end-to-end and PAT suites pass. Every table is the same before and after PAT. | WC-26 to WC-29, WC-43 |
| 4 | A restart applies no migration again. | WC-41 |
| 5 | The baseline image starts on a new database and creates released, pending, held, approved, settled, and returned wires. | WC-42 |
| 6 | The current image starts on that database. The wires, audit events, message file, and balance are unchanged. | WC-42 |
| 7 | Applied migrations are unchanged, and the number of new migrations is recorded. | WC-42 |
| 8 | Wires created before the upgrade can be approved and released, and PAT passes again. | WC-42, WC-43 |
| 9 | The scheduled job writes the [settlement files](../domain/settlement-file.md) in the shipped image. Later runs and a restart do not change them. The settled wire and the returned wire are in exactly one file. | WC-49, WC-50 |
| 10 | The [demo reset](ci-cd.md#nightly-reset) restores the same rows that a new installation has. | WC-55 |

[MigrationOrderTest](../../wire-service/src/test/java/com/wirecheck/MigrationOrderTest.java)
runs with `./mvnw -B clean verify`. It stops after V1 to check the empty schema and the
audit trigger, confirms that a wire stored at V1 survives V2, and confirms that Flyway
stops when an applied migration has changed.

## End-to-end journeys

[WireE2eTest](../../qa-automation/src/test/java/com/wirecheck/qa/WireE2eTest.java)
has three tests in the `e2e` group.

| Test | What it checks |
| --- | --- |
| `wireMovesFromEntryToReturnAcrossThreeRoles` | The maker enters a 12,500.00 CAD wire in the browser. The checker approves and releases it in a second session. Compliance settles it and returns it through the API, then sees the result in a third session. Balances are checked at each step, and sending the return twice credits the account once. |
| `pacs008MessagesReconcileWithAccountMovements` | Four released wires each produce a message file. The file totals per currency match the account debits. One wire is then rejected and one returned, and only the two settled wires stay debited. |
| `servesTheOperatorPagesWithoutQaRoutes` | The checker can open the approval queue, and the QA fixture routes return 404. |

WireCheck has no page for settlement or returns, so compliance sends those messages
through the API.

## Payment messages

WireCheck creates one `pacs.008` message for each released wire. The end-to-end suite saves
the messages for four wires and reconciles them as a set. For each message, it checks:

- The [teaching schema](../domain/messages.md) and a message ID that no other message uses.
- The message ID, end-to-end ID, value date, currency, amount, and creditor name against the API.
- The total per currency against the change in the account balance.

The messages are saved in `.local/release.RUN/e2e/pacs008-messages`.

## Settlement file in the shipped image

The image has no test clock, and a business date closes only at its 16:00 cutoff. The script
therefore changes two wires in its own database so that they settled seven days earlier, and returns one of them. It then
runs the job every five seconds. The settlement files are saved in `.local/release.RUN/settlement-files`.

The journey from API entry through browser release and settlement to a parsed file needs the test
clock, so it runs in the [browser suite](ui-automation.md).

## Post-application testing

[WirePatTest](../../qa-automation/src/test/java/com/wirecheck/qa/WirePatTest.java)
is the `pat` group. It only reads, so it can run against any deployed instance.

| Check | What it proves |
| --- | --- |
| `isHealthy` | Health is `UP`. |
| `runsTheDeployedRevision` | `/actuator/info` reports the commit that was deployed. |
| `hasEveryMigrationOfTheRevision` | The Flyway version in the database is at least the newest migration of the release. |
| `servesTheOpenApiDocument` | The OpenAPI document and Swagger UI load, and the document has the expected routes. |
| `holdsTheSeededReferenceData` | The four accounts, holidays, and watchlist are present. Balances are left out, because visitors can change them. |
| `listsSettlementFiles` | The list of settlement files can be read. It can be empty. |
| `issuesAReadOnlyToken` | The PAT user gets a token with only the `VIEWER` role, and the token works. |
| `rejectsBadSignInsAndTokens` | A wrong password, a missing token, and a token with a wrong signature are refused. |

PAT cannot create, approve, or move money, for three reasons:

- Its user has the `VIEWER` role. A [service test](../../wire-service/src/test/java/com/wirecheck/HostedDemoTest.java) tries
  every writing route of the app with that role and gets 403 each time.
- A guard in the suite fails a check that sends anything other than a read or a sign-in.
- The release checks compare every table before and after PAT.

The PAT user exists only where its password hash is set. The [hosted demo](ci-cd.md#users-of-the-hosted-demo) keeps its
password in GitHub secrets. The release checks create a new password for each run. To run PAT against another instance:

```bash
BASE_URL=https://example.test WIRECHECK_PAT_PASSWORD=... ./scripts/run-hosted-pat.sh REVISION
```

A missing setting fails the suite, so no check is skipped without notice.

An image reports its revision only when it is built with one. Otherwise it
reports `unknown`:

```bash
WIRECHECK_REVISION=$(git rev-parse HEAD) docker compose up -d --build
```

`/actuator/info` is public, like `/actuator/health`, and shows only this value.

## Limits

- The upgrade from `v0.7.0` applies one migration, V3, which only extends the list of roles.
- PAT has run only against local containers. The [hosted run](ci-cd.md#hosted-demo) waits for the Render setup.
- The upgrade stops the app before the new version starts. Running two versions side by
  side is not tested.

## Verified baseline

Both runs used the image built from `6c6a13c` and upgraded from `v0.6.1`.

| Run | End to end | PAT | PAT after the upgrade | Settlement job | Deployment steps |
| --- | --- | --- | --- | --- | --- |
| Local Chrome 159 | 2 of 2 passed | 7 of 7 passed | 7 of 7 passed | 1 of 1 passed | All passed |
| Selenium container with Chrome 159 | 2 of 2 passed | 7 of 7 passed | 7 of 7 passed | 1 of 1 passed | All passed |

The PAT count includes one row for each role. The [planted-change check](../evidence/phase6-release-mutation-check.md)
shows which step fails when the image, a migration, or a message file is wrong.
