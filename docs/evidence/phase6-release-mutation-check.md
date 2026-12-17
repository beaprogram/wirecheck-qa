# Phase 6 planted-change check

This check shows that the [release checks](../qa/release-testing.md) fail when the
image, its migrations, or its message files are wrong. Each change was made on its own in a
separate copy of the source. None of them were added to this repository.

| Item | Value |
| --- | --- |
| Date | 2026-12-17 |
| Source | The code committed as `9325aec` |
| Command | `./scripts/run-release-tests.sh` |
| Environment | Local Chrome 159, Java 21, macOS, Docker image with PostgreSQL 16.16 |
| Upgrade baseline | `110d46e` |
| Unmodified result | Every step passes |

## Results

| Change | Failed step | Message |
| --- | --- | --- |
| 1. A return does not credit the account | End to end, 2 of 2 tests | Amount is 4977399.89, expected 4989899.89 |
| 2. The message file rounds the amount to whole dollars | End to end, 1 of 2 tests | Amount is 100, expected 100.10 |
| 3. A new V3 migration clears reserved balances | Upgrade | `reservedBalance` changed from 80.00 to 0.00 |
| 4. V1 is edited after it was applied | Upgrade | Migration checksum mismatch for migration version 1. The new app does not start. |
| 5. The image reports the wrong revision | PAT, 1 of 7 tests | `runsTheExpectedRevision` failed |
| 6. The image contains a QA fixture route | PAT, 1 of 7 tests | QA fixture routes must not be deployed |

Changes 3 and 4 pass on an empty database. Only the upgrade finds them.

Changes 1, 2, 4, 5, and 6 ran just before the migration order fix listed at the end of this page.
That fix does not affect the steps that caught them.

## A valid new migration

A V3 migration that adds an optional column passed every step. The upgrade reported
one new migration and kept the existing records. This covers the pending migration that
the current revisions do not have.

## PAT with missing settings

PAT ran without `pat.revision` and `pat.write`. Five checks passed, two were skipped, and
the database had no wires afterwards.

## Problems found in the checks

These were mistakes in the new checks. The service behaved correctly.

- The QA route check looked for the wrong text in the 404 response.
- The script expected exactly V1 and V2, so it rejected any new migration. It now reads
  the expected order from the migration files.
- Chrome changed `http://app:8080` to HTTPS because `.app` is on its HTTPS-only list. Remote
  mode now uses the container name.
- The database reset before the upgrade also removed the Selenium container. The script
  now starts it again.
