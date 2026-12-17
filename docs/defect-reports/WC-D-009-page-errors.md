# WC-D-009 The pages answer errors with raw JSON or the Whitelabel page

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Minor |
| Priority | P2, fix before the next deployment |
| Affected revision | `v0.8.0` (`df9e6ff`) and earlier |
| Environment | The shipped image of `v0.8.0` in Docker Compose, PostgreSQL 16.16, macOS with Colima |
| Requirement and case | SYS-04, [WC-61](../qa/test-cases.md#exploratory-findings) and WC-38 |
| Fix commit | `08fff2d` `fix(pages): plain form amounts and readable error pages` |
| Retest revision | `08fff2d`, [CI run 50176723592](https://github.com/beaprogram/wirecheck-qa/actions/runs/50176723592) on `main` |

## Preconditions and synthetic data

A browser session for any demo user, and the `pat` user with the `VIEWER` role for the 403 case. The requests send
`Accept: text/html` as a browser does. Found in [ET-01](../exploratory/et-01-session.md), area 6.

## Reproduction

Open each address in a signed-in browser:

1. `/wires?status=FOO` and `/wires?page=abc`
2. `/no-such-page`
3. `/wires/new` as a user whose role cannot open it

## Expected and observed

| Address | Expected | Observed |
| --- | --- | --- |
| Bad filter or page | A WireCheck page that says the address is wrong, status 400 | Raw problem JSON |
| Unknown address | A WireCheck page that says the page does not exist, status 404 | Raw problem JSON |
| Page for another role | A WireCheck page that says the role cannot open it, status 403 | Spring Boot "Whitelabel Error Page" |

## Triage

Minor. Nothing is exposed and access control works, but an operator is left on a page with no way back and wording meant
for a program. The API's problem bodies are correct and must not change.

## Root cause and fix

Problem details are switched on for the whole app, so errors outside the API controllers also became JSON. There was
also no `error` template, so the error controller fell back to the Whitelabel page. The fix adds `templates/error.html`
with wording for 400, 403, 404, and other errors. `WirePages` shows it for a bad parameter. A new `PageErrors`
advice shows it for an unknown address when the request is not under `/api/` and accepts HTML. Every other request
still gets the problem body.

## Retest and adjacent checks

- `WireServicePostgresTest.acceptsOnlyPlainAmountsAndShowsReadablePageErrors` checks the 400 and 404 pages, and that
  an API address and a client without HTML still get JSON.
- The 403 page needs the server's real error dispatch, which MockMvc skips. `WireE2eTest.servesTheOperatorPagesWithoutQaRoutes`
  checks it against the shipped image, and the browser suite checks it for every role in WC-38.
