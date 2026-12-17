# WC-D-006 Spelling changes avoid a watchlist match

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Critical |
| Priority | P1, fix before the next deployment |
| Affected revision | `v0.8.0` (`df9e6ff`) and earlier |
| Environment | The shipped image of `v0.8.0` in Docker Compose, PostgreSQL 16.16, macOS with Colima |
| Requirement and case | BR-08, [WC-22](../qa/test-cases.md#screening-xml-concurrency-and-interfaces) and [WC-58](../qa/test-cases.md#exploratory-findings) |
| Fix commit | `6fe3a15` `fix(screening): match watchlist names whatever their spelling` |
| Retest revision | `08fff2d`, [CI run 50176723592](https://github.com/beaprogram/wirecheck-qa/actions/runs/50176723592) on `main` |

## Preconditions and synthetic data

The seeded synthetic watchlist entry `fixture screening match`. Maker and checker API users. A new destination for each
wire. Found in [ET-01](../exploratory/et-01-session.md), area 2.

## Reproduction

1. As `maker`, create a 50.00 CAD domestic wire to each creditor name below with `POST /api/v1/wires`.
2. Read each wire's status.

| Creditor name | What differs |
| --- | --- |
| `Fixture  Screening Match` | Two spaces |
| `Fixture Screening Match.` | Full stop |
| `Fixture Scréening Match` | Accent |
| `Fixture Screening‐Match` | Hyphen U+2010 in place of a space |
| `Ｆixture Screening Match` | Full-width letter |

## Expected and observed

| | Expected | Observed |
| --- | --- | --- |
| Status | `ON_HOLD` until the compliance officer decides | `APPROVED` with no hold, ready for release |
| Exact name, upper case, outer spaces | `ON_HOLD` | `ON_HOLD` |

## Triage

Critical. A wire to a listed party could be released without the compliance decision the hold exists to force. The
test plan rates a bypass that permits an unauthorized release as critical. Anyone who can create a wire
can reach it, with no special access.

## Root cause and fix

`Screening.watchlistHit` compared the name after `strip()` and `toLowerCase()` only. The fix adds
`Screening.normalize`: NFKD decomposition, then it removes combining marks and invisible format characters, lowercases,
and turns every run of characters that are not letters or digits into one space. The seeded entry is already in this
form. The QA fixture that adds watchlist names uses the same function.

A name with an extra word, such as `Fixture Screening Match Ltd`, still avoids an exact match. Catching it needs fuzzy
matching with a tuned threshold. That is ET-01 question Q2 and a known limit in the [test strategy](../qa/test-strategy.md#risk-and-evidence).

## Retest and adjacent checks

- `DomainRulesTest.matchesWatchlistNamesWhateverTheirSpacingAccentsOrCharacterForms` covers the five names above plus
  a zero-width space, a direction override, and hyphens. All eight failed on `v0.8.0` and pass with the fix.
- The Cucumber scenario for WC-22 is now an outline with three spellings. All are held.
- WC-23 to WC-25 still pass, including the rescreen at approval and release.
