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

The suite uses the same disposable app and database as the API tests. If a test
fails, the run saves one screenshot per open session under `reports/screenshots`.

`full` does not include this suite, so it can run on machines without Chrome. Call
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
| Browser suite (`ui`) | 12 | 0 | 0 | 0 |

The count includes each data row. The suite also passed 10 consecutive runs. The
[planted-bug check](../evidence/phase5-ui-mutation-check.md) shows which tests fail
when the pages break.

Chrome logs "Unable to find CDP implementation" when it is newer than the installed
Selenium tools support. The suite does not use those tools, so the warning has no effect.
