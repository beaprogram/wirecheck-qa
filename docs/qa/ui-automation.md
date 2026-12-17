# Browser automation

The browser suite runs operator journeys in headless Chrome with Selenium 4.55.0
and TestNG. It signs in as each role, uses the visible controls, and then checks
the stored wire, audit history, and balances through the API.

## Run the suite

Install Google Chrome, prepare Java 21 and Docker as described in the [environment
setup](environments.md#configuration-and-execution), then run:

```bash
./scripts/run-api-tests.sh ui
```

Selenium Manager downloads a ChromeDriver that matches the installed Chrome, so the
first run needs network access. The script turns off Selenium's usage statistics.

The suite uses the same disposable app and database as the API tests.

### Use the Selenium container

```bash
./scripts/run-api-tests.sh ui -Dbrowser.mode=remote
```

Remote mode starts the pinned `selenium/standalone-chrome` service from
[docker-compose.yml](../../docker-compose.yml) in its own Compose project, runs the
tests in its Chrome, and removes it. It does not need Chrome on the host.

| Property | Default | Use |
| --- | --- | --- |
| `browser.mode` | `local` | `local` starts Chrome on this machine. `remote` uses a Selenium server. |
| `browser.remote.url` | `http://127.0.0.1:4444` | Address of the Selenium server. The script sets it. |
| `browser.base.url` | `BASE_URL` | Address of the app as the browser sees it. The script sets it in remote mode. |

On Linux, the script makes the app listen on all interfaces in remote mode so that
the container can reach it. Use an isolated runner. [GitHub Actions](ci-cd.md#github-actions)
runs this path on Ubuntu for every pull request.

### Review a failure

When a test fails, each open browser session adds a screenshot, the page source,
and the browser console log to that test's Allure result. The page source hides
the CSRF token. Results are saved in the run's `reports/allure-results` directory.

```bash
./mvnw -N io.qameta.allure:allure-maven:3.2.0:report \
  -Dallure.results.directory="$PWD/.local/api-ui.RUN/reports/allure-results" \
  -Dallure.report.directory="$PWD/.local/allure-report"
```

Replace `RUN` with the suffix printed at the end of the run.

`full` does not include this suite or the [release checks](release-testing.md), so it can run on machines without Chrome. Call
`ui` as a separate CI step.

## Coverage

| Test | Requirements and cases | What it checks |
| --- | --- | --- |
| `signsInAndOutAndRefusesAWrongPassword` | SYS-03, WC-38 | Anonymous redirect, wrong password message, sign-in, and sign-out |
| `showsAndAllowsOnlyThePagesForEachRole` | SYS-03, WC-38 | Links and blocked pages for the maker, checker, and compliance user |
| `marksAnInvalidAmountKeepsTheEntryAndAcceptsTheCorrection` | SYS-04, WC-37 | Error linked to its field, kept input, and the corrected submission |
| `switchesRoutingTabsAndSubmitsAnInternationalWire` | BR-01, BR-09, WC-06, WC-07, WC-37 | Fields on each tab, invalid IBAN, USD release, and visible XML |
| `separatesMakerAndCheckerFromEntryToRelease` | BR-05, BR-09, SYS-01, WC-15, WC-16, WC-38 | Two sessions, approval queue, approver, XML, and matching audit history in the page and API |
| `explainsAnActionThatIsNoLongerAvailable` | BR-10, SYS-01, WC-33 | Message shown when another user has already changed the wire |
| `letsOnlyTheMakerConfirmASuspectedDuplicate` | BR-07, WC-20 | Duplicate flag, blocked checker actions, and maker confirmation |
| `decidesAHoldFromTheComplianceQueue` | BR-08, WC-22, WC-23, WC-24 | Hold queue, review reason, clearance, and rejection |
| `carriesAReleasedWireIntoTheNightlySettlementFile` | BR-12, BR-09, WC-50 | API entry, browser release, settlement, and the parsed file compared with the message and balance |
| `keepsTheStatusFilterWhilePaging` | SYS-02, SYS-04, WC-39 | Filtered rows, next and previous pages, and no repeated wires |

The suite covers desktop Chrome only. It does not check other browsers, small
screens, or accessibility beyond the link between a field and its error.

## Write a browser test

- Find elements by `data-testid` through the page objects `LoginPage`,
  `WireListPage`, `NewWirePage`, and `WirePage`. Keep assertions in
  [WireUiTest](../../qa-automation/src/test/java/com/wirecheck/qa/WireUiTest.java).
- Use one [Browser](../../qa-automation/src/test/java/com/wirecheck/qa/Browser.java)
  for each signed-in role. The test class closes every session it opens.
- Use `follow` for any click that loads a page. It waits for the new page, so
  tests need no fixed delays.
- Create accounts and starting wires with the API fixtures. Use the browser for
  the behaviour under test.

## Verified baseline

| Run | Tests run | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| Browser suite, local Chrome 159 | 13 | 0 | 0 | 0 |
| Browser suite, Selenium container with Chrome 159 | 13 | 0 | 0 | 0 |

The count includes each data row. The Phase 5 version of the suite, with 12 tests, also passed 10 consecutive runs. The
[planted-bug check](../evidence/phase5-ui-mutation-check.md) shows which tests fail
when the pages break.

Chrome logs "Unable to find CDP implementation" when it is newer than the installed
Selenium tools support. The suite does not use those tools, so the warning has no effect.
