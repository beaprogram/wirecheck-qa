# Test data and isolation

All test data describes a fictional Maritime Harbour Bank. Use invented
display names, routing values, account identifiers, references, balances,
and watchlist entries. Keep runtime configuration in the ignored local
`.env` or the CI environment. Keep raw authentication headers and database
passwords out of test reports.

## Which fixtures to use

| Fixture | Source | Use |
| --- | --- | --- |
| Fixed demo accounts and users | [Flyway V2](../../wire-service/src/main/resources/db/migration/V2__synthetic_demo_data.sql) supplies active CAD and USD, frozen CAD, and low-balance CAD accounts plus maker, checker, and compliance users. | Local walkthrough, smoke, and known account-state cases. Read and record each current balance before assertions on a persistent demo. |
| Calendar and screening | Flyway V2 supplies MHB's calendar for 2026 and 2027 and `fixture screening match`. | Test cutoff, weekend and observed holidays. Vary the watchlist name's letter case for the initial hold case. Insert a fresh synthetic watchlist entry in a disposable PostgreSQL test whenever a late screening condition is needed. |
| In-process builders | `DomainRulesTest` constructs synthetic `WireRequest` values. `WireServicePostgresTest` inserts fresh debtor accounts with explicit balances and builds wires using the service and HTTP entry points. | Unit and database integration checks. Use seeded accounts only when their fixed attributes are relevant. |
| Service HTTP fixtures | Use `POST /api/v1/wires` to create a wire and the existing action endpoints to advance it to the required state. Use `GET /api/v1/accounts/{id}` to read starting and ending balances. | Manual API setup and REST Assured fixtures. Carry IDs from each response into the remainder of that scenario. |
| Test-classpath fixtures | The QA bootstrap provisions synthetic accounts, watchlist entries, settlement files, and a controllable clock through token-protected HTTP routes. A dual-role test identity exercises `SELF_APPROVAL` over HTTP. | External regression on an isolated stack. The shipped service has read-only account API and the three seeded role identities. The self-approval branch already has a service-level integration assertion. |
| ISO messages | Build originals and returns from the current wire's message ID, end-to-end ID, amount and currency. | Check the [teaching message examples](../domain/messages.md). Treat a wrong original reference or return amount as a distinct test input. |

## Build and isolate cases

- Use a stable case ID in the run record and generate a fresh idempotency
  key and creditor account for each ordinary creation. Reuse the exact same
  key and logical body for idempotency replay. For suspected duplicates,
  change the key and preserve the debtor, destination, amount, and currency.
- Assert monetary differences with decimal values and compare both
  available and reserved balances. Use a fresh debtor for balance-sensitive
  and concurrent tests where possible. Start racing requests from a shared
  barrier. Check HTTP outcomes, the final state, and the single resulting
  balance movement.
- Pass known instants into the test clock and record both the UTC instant
  and Halifax date. In-process tests reset it before each method. Serialize
  external clock changes within a disposable stack or use separate stacks
  for parallel workers. The fixture and clock routes run from the test classpath with the
  QA profile. The deployable application JAR excludes them.
- Read persisted audit events through the service for history checks.
  Let each test keep its own wire history for diagnosis. The database
  integration suite starts a disposable Testcontainers database and
  removes it at the end of the run.

## External runs and cleanup

Give every external regression or load run its own Compose project, environment
file, and database volume. Assign unused published ports so the existing
WireCheck demo can keep running. Remove the dedicated database volume after
saving the reports. For release upgrades, restore a copy of the prior release's
synthetic database into a separate test environment and preserve it until
pre/post comparisons finish.

For shared or deployed demos, use uniquely named synthetic fixtures, controlled
smoke volume, and permission to create and return a wire. Preserve the
append-only audit records. Clean up shared demo fixtures through an approved
demo reset when configured. Report cases that require disposable data as
blocked in a shared environment.
