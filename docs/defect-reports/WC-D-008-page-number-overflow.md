# WC-D-008 A very large page number shows a negative page

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Minor |
| Priority | P3, fix before release 1.0 |
| Affected revision | `v0.8.0` (`df9e6ff`) and earlier |
| Environment | The shipped image of `v0.8.0` in Docker Compose, PostgreSQL 16.16, macOS with Colima |
| Requirement and case | SYS-04, [WC-61](../qa/test-cases.md#exploratory-findings) |
| Fix commit | `08fff2d` `fix(pages): plain form amounts and readable error pages` |
| Retest revision | `08fff2d`, [CI run 50176723592](https://github.com/beaprogram/wirecheck-qa/actions/runs/50176723592) on `main` |

## Preconditions and synthetic data

Any signed-in user. Found in [ET-01](../exploratory/et-01-session.md), area 4.

## Reproduction

Open `/wires?page=2147483647`.

## Expected and observed

| | Expected | Observed |
| --- | --- | --- |
| Page label | `Page 2147483648` and an empty list | `Page -2147483648` |
| API | 200 with no items | 200 with no items |

## Triage

Minor. Only someone who edits the address sees it, and no data is shown or changed.

## Root cause and fix

The template added 1 to the largest `int`, which wrapped around. The fix does the page arithmetic in the template
with `long` values. The API already counted the offset as a `long`.

## Retest and adjacent checks

`WireServicePostgresTest.acceptsOnlyPlainAmountsAndShowsReadablePageErrors` opens the page and expects
`Page 2147483648`. The browser paging case WC-39 still passes.
