# WC-D-007 A wire released after its value date keeps the past date

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Major |
| Priority | P1, fix before the next deployment |
| Affected revision | `v0.8.0` (`df9e6ff`) and earlier |
| Environment | The shipped image of `v0.8.0` in Docker Compose, PostgreSQL 16.16, macOS with Colima |
| Requirement and case | BR-04 and BR-09, [WC-59](../qa/test-cases.md#exploratory-findings) |
| Fix commit | `9eaf1fd` `fix(release): move a late wire to the current value date` |
| Retest revision | `08fff2d`, [CI run 50176723592](https://github.com/beaprogram/wirecheck-qa/actions/runs/50176723592) on `main` |

## Preconditions and synthetic data

A wire over the 10000.00 limit waits in `PENDING_APPROVAL`. Its value date is in the past, as it would be after a
weekend in the queue. In the session the date was set with SQL to 2026-12-14 on December 17. Found in
[ET-01](../exploratory/et-01-session.md), area 3.

## Reproduction

1. As `maker`, create a 10000.01 CAD wire. It waits for a checker.
2. Move its value date back: `UPDATE wires SET value_date = '2026-12-14' WHERE id = '<id>'`. The service test instead
   moves its clock forward from Thursday, July 2 to Monday, July 6, 2026.
3. As `checker`, approve and release it, then read `GET /api/v1/wires/<id>/pacs008`.

## Expected and observed

| | Expected | Observed |
| --- | --- | --- |
| `IntrBkSttlmDt` | The current value date, December 17 | December 14, three days before `CreDtTm` |
| Settlement file detail | The date of the file it appears in | The writer reads the same past date |
| Audit | Shows the change of date | No event, since nothing changed |

## Triage

Major. A receiving bank would get a back-valued instruction, and the file to the core system would disagree with its own
business date. No money is lost or doubled, and the wire can only be late if a checker waits, so it is not critical.
Every wire over the limit that waits past a cutoff reaches it.

## Root cause and fix

The value date was set once at intake from the cutoff calendar and never looked at again. The fix makes release compare
it with the value date for the release time. A late wire moves to the current one before its message is built, and the
audit trail gets `VALUE_DATE_ROLLED | <old> to <new>`. A wire released on time is unchanged.

## Retest and adjacent checks

- `WireServicePostgresTest.releasesAWireThatWaitedPastItsValueDateOnTheCurrentOne` checks the API value date, the
  `pacs.008` date, the audit event, and that an on-time wire gets no event. It failed on `v0.8.0` and passes with the fix.
- WC-12 to WC-14 cutoff cases and the settlement cases WC-45 to WC-51 still pass.
