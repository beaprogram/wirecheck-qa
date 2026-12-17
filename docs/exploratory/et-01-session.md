# ET-01 session notes

These notes follow the [charter](et-01-charter.md). The charter was committed in `7c2cc50` before the session started.

| Item | Actual |
| --- | --- |
| Revision | `v0.8.0` (`df9e6ff`), built from the tag in a clean worktree |
| Environment | Docker Compose project `wirecheck-et01` on the reference computer: the shipped image, PostgreSQL 16.16, and the reset and PAT users switched on. macOS with Colima. |
| Start and end | December 17, 2026, 18:30:14 to 18:34:02 Atlantic time |
| Time used | 4 minutes of the 75 minute box |
| Tester | Claude Code, an AI agent, at the request of the maintainer |
| Tools | curl and jq for the API and the pages, `psql` for balances and audit events |

## How the time was used

The charter ends a session when the box runs out or when every area has been tried at least once. The second condition
came first. An agent sends a batch of probes in one step and reads all the answers together, so the six areas took four
minutes of clock time. A person following the same charter would need most of the box. The charter's tools listed headless
Chrome for the pages, but the session read the pages as HTML with curl instead, so it saw what a page says, not how it looks.

Two things the charter did not plan for turned out to matter:

- The pages need a browser `Accept` header to show what a person sees. Without it, some errors looked fine as JSON.
- Watchlist and duplicate checks share the 24 hour duplicate window, so probes with the same amount and destination
  raised duplicate flags that hid the screening result. Later probes used a new destination for each wire.

## Notes by area

### 1. Amount formats

- API, JSON number: `1e2` and `1e-2` are accepted as `100.00` and `0.01`. They are valid JSON numbers. A quoted amount such as `"12.30"` is accepted as a number. `100.000` is rejected because
  it has three decimals.
- Form: `1e2`, `+5`, `.5`, `5.`, Arabic-Indic `١٠٠`, and full-width `５０` were all accepted, and each wire was approved.
  `١٠٠` became 100.00 and `５０` became 50.00. The form's own rule is plain digits. **Bug, F1.**

### 2. Avoiding the checks

- Watchlist entry `fixture screening match`. Held, as expected: the exact name, upper case, and spaces around the name.
- Released with no hold: a double space inside the name, a trailing full stop, an accent (`Scréening`), the Unicode
  hyphen U+2010 in place of a space, and full-width letters. A ` Ltd` suffix was also released. **Bug, F2.**
- Duplicates. Flagged, as expected: spaces around the destination, BIC8 against the same BIC11 ending in `XXX`, lower case,
  and an IBAN with spaces.
- Not flagged: domestic account `04242` against `4242` at the same institution and transit. **Question, Q1.**

### 3. Timing

- A pending wire was given a value date three days in the past with SQL, which matches a wire that waited for approval
  over a weekend. The checker approved and released it. The `pacs.008` carried `IntrBkSttlmDt` 2026-12-14 while its
  creation time was 2026-12-17. The settlement file writer reads the same field, so its detail record would carry the
  past date too. **Bug, F3.**
- A `pacs.002` with `RJCT` after `ACSC` on a settled wire returns 409 `INVALID_TRANSITION`. A second `ACSC` is accepted
  and changes nothing. Three identical `pacs.004` returns credited the account once and recorded one return event.

### 4. Paging and filters

- `/wires?page=2147483647` shows "Page -2147483648". The API answers 200 with no items, and `page=99999999999`
  returns 400. **Bug, F4.**
- `page=-1` shows the "Wire unavailable" page, as expected.

### 5. Sessions and roles

- The `VIEWER` user sees the wire list and details with no action buttons. `/wires/new` and the approval queue return 403.
- Browser sessions and tokens issued before a demo reset still work after it. That is expected: the reset changes data,
  not users. A wire page that a reset removed says "The wire does not exist."
- Signing out was not tried.

### 6. Errors and messages

- A browser gets raw JSON for `/wires?status=FOO`, `/wires?page=abc`, and an unknown address such as `/no-such-page`.
  The viewer's 403 on `/wires/new` shows the Spring Boot "Whitelabel Error Page". **Bug, F5.**
- XML with an external entity, a billion laughs document, and a body that is not XML all return 400 `INVALID_XML`.
- A `pacs.004` with a blank return reason returns `INVALID_XML`. The message does not say which field is wrong. **Question, Q4.**
- A creditor name with an emoji is released, and the message file has it correctly encoded.
- A creditor name with the right-to-left override U+202E is accepted and shown with the control character in the page,
  so `Fixture ‮ecnarusni‬ Ltd` displays as `Fixture insurance Ltd`. **Question, Q3.**

## Findings and triage

Severity follows the [defect lifecycle](../qa/test-plan.md#defect-lifecycle). Each bug has a report, a fix, and a test
that failed on `v0.8.0` and passes with the fix.

| ID | Kind | Finding | Severity and priority | Decision |
| --- | --- | --- | --- | --- |
| F1 | Bug | The form accepts exponents, signs, and digits from other scripts as amounts | Minor, P3 | Fixed. [WC-D-005](../defect-reports/WC-D-005-form-amount-formats.md) |
| F2 | Bug | Spacing, accents, punctuation, and character forms avoid a watchlist match | Critical, P1 | Fixed for these forms. Suffixes stay a known limit, see Q2. [WC-D-006](../defect-reports/WC-D-006-watchlist-match-avoided.md) |
| F3 | Bug | A wire released after its value date keeps the past date | Major, P1 | Fixed. [WC-D-007](../defect-reports/WC-D-007-past-value-date-on-release.md) |
| F4 | Bug | A very large page number shows a negative page | Minor, P3 | Fixed. [WC-D-008](../defect-reports/WC-D-008-page-number-overflow.md) |
| F5 | Bug | The pages answer errors with raw JSON or the Whitelabel page | Minor, P2 | Fixed. [WC-D-009](../defect-reports/WC-D-009-page-errors.md) |
| Q1 | Question | Are leading zeros in a domestic account number significant for the duplicate check? | Not rated | Deferred to the payments reviewer. Account formats differ by institution, so stripping zeros could merge two real accounts. |
| Q2 | Question | Should screening catch a name with an extra word, such as ` Ltd`? | Not rated | Deferred. It needs fuzzy matching and a tuning decision. Recorded as a limit in the [test strategy](../qa/test-strategy.md). |
| Q3 | Question | Should creditor names refuse direction override characters? | Not rated | Deferred. Screening now ignores them, so they cannot avoid a match. The display risk stays until names refuse them. |
| Q4 | Question | Should a blank return reason name the field instead of `INVALID_XML`? | Not rated | Won't fix for release 1.0. The XSD check runs first and does not name fields. |
| Q5 | Question | Should the API refuse JSON exponents and quoted amounts? | Not rated | Won't fix. Both are valid JSON for a number, the value is exact, and the decimal rules still apply. |

## Follow-up

- The fixes are covered by [WC-58 to WC-61](../qa/test-cases.md#exploratory-findings) and were rerun with every suite.
- A second session should start from Q1 to Q3 once they have answers, and should include a person using real browsers and
  small screens, which this session did not cover.
- The hosted demo was not used. The charter only planned it for a cold start, and the deployment job already measures
  start times.
