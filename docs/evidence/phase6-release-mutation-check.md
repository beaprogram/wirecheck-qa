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

## Settlement file faults

These faults were planted in copies of the code committed as `f52aae1`. Each copy ran the service
tests, the API suite, and the browser suite with local Chrome.

| Fault | Service, 76 tests | API, 36 tests | Browser, 13 tests |
| --- | ---: | ---: | ---: |
| None | 0 failed | 0 failed | 0 failed |
| 7. The hash total is added in a 32-bit integer | 1 failed | 1 failed | 0 failed |
| 8. The writer makes the creditor name one character short and the filler one longer | 1 failed | 3 failed | 1 failed |
| 9. The copybook has the same one-character error, and the writer is correct | 0 failed | 3 failed | 1 failed |

| Fault | Example failure | Message |
| --- | --- | --- |
| 7 | `keepsTheHashTotalExactBeyondA32BitNumberOfCents` | Hash total is 2050327.04, expected 45000000.00. |
| 8 | `carriesAReleasedWireIntoTheNightlySettlementFile` | DTL-SETTLED-AT at position 330 has an invalid value: [0260914150000 ] |
| 9 | `carriesAReleasedWireIntoTheNightlySettlementFile` | DTL-CREDITOR-ROUTING at position 260 has an invalid value: [ 00000002  ] |

- The wrong total in fault 7 is a positive number that fits its field, so only the comparison finds it.
  The browser journey has one small wire and cannot show this fault.
- Faults 8 and 9 keep every record at its full length, so a length check alone would pass.
- The service tests do not read the copybook. The API and browser suites do, and they find fault 9.

## Omitted return

`v0.6.1` writes returned wires to the file. In a copy of the code committed as `838ec8e`, the job
left the return records out. The trailer still agreed with the records that were written, so the file
was valid on its own.

| Fault | Service, 76 tests | API, 37 tests | Browser, 13 tests |
| --- | ---: | ---: | ---: |
| None | 0 failed | 0 failed | 0 failed |
| 10. The return records are omitted | 1 failed | 3 failed | 0 failed |

| Test | Message |
| --- | --- |
| `reconcilesEachMovementWithTheDatabaseAndItsMessage` | The net movement of the account is 10359.52 in the file and 10350.52 in the ledger. |
| `writesAReturnAfterCutoffToTheNextFile` | Hash total is 0.00, expected 123.45. |
| `writesEachMovementOnceAndCatchesUpOnMissedNights` | The record types are H, D, T, expected H, D, R, T. |

The browser journey settles one wire and does not return it, so it cannot show this fault.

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
