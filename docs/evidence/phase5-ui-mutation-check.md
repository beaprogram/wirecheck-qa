# Phase 5 planted-bug check

This check shows that the [browser suite](../qa/ui-automation.md) fails when the
operator pages break. Each bug was planted on its own in a separate copy of the
source. None of the bugs were added to this repository.

| Item | Value |
| --- | --- |
| Date | 2026-12-17 |
| Source | The code committed as `9dc535d` |
| Command | `./scripts/run-api-tests.sh ui` |
| Environment | Headless Chrome 159, Selenium 4.55.0, Java 21, macOS, disposable app and PostgreSQL 16.16 |
| Unmodified result | 12 tests, all passing |

## Results

| Bug | Changed file | Tests failed | Cases |
| --- | --- | ---: | --- |
| 1. The Next link drops the status filter | `wires.html` | 1 of 12 | WC-39 |
| 2. Any signed-in user can open the approval queue | `SecurityConfig.java` | 2 of 12 | WC-38 |
| 3. The approval button is shown to every role, including the maker | `wire.html` | 2 of 12 | WC-16, WC-23, WC-38 |
| 4. The amount field shows no error message | `new-wire.html` | 1 of 12 | WC-37 |

| Bug | Failed test | Message |
| --- | --- | --- |
| 1 | `keepsTheStatusFilterWhilePaging` | Sets differ: expected [PENDING_APPROVAL] but got [PENDING_APPROVAL, APPROVED, REJECTED] |
| 2 | `showsAndAllowsOnlyThePagesForEachRole`, maker row | MAKER must not open /wires/approval-queue expected [true] but found [false] |
| 2 | `showsAndAllowsOnlyThePagesForEachRole`, compliance row | COMPLIANCE must not open /wires/approval-queue expected [true] but found [false] |
| 3 | `separatesMakerAndCheckerFromEntryToRelease` | The maker must not see the approval action expected [false] but found [true] |
| 3 | `decidesAHoldFromTheComplianceQueue`, clearance row | expected [false] but found [true] |
| 4 | `marksAnInvalidAmountKeepsTheEntryAndAcceptsTheCorrection` | NoSuchElement: Unable to locate element [data-testid='error-amount'] |

Bug 3 changes only the page. The server still refuses approval by the maker, which
the API tests and scenarios check separately.

Each failure saved a screenshot of every open session.

## Failure evidence in both browser modes

Bug 3 was planted again after remote mode and Allure were added. The same two tests
failed with local Chrome and with the Selenium container. In both modes, each failed
test had a screenshot, the page source with the CSRF token hidden, and the browser
console log in its Allure result. Passing tests had no attachments.

## Stability

An early version of the suite failed intermittently with the ChromeDriver error
"Node with given id does not belong to the document". The page-change wait was
polling an element on the old page while Chrome replaced it. The wait now marks the
old page and looks for a loaded page without the mark. After that fix, the suite
passed 10 consecutive runs, each with a new app, database, and browser sessions.
