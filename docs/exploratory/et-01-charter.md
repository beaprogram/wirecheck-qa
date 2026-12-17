# ET-01 charter: money rules at their edges

**Explore** how WireCheck accepts, routes, and protects a wire when the input or the timing is unusual,
**with** the operator pages, the API, and the published demo users,
**to discover** risks that the scripted suites do not cover: money moving more than once, a check that can be avoided,
or a message that misleads an operator.

| Item | Plan |
| --- | --- |
| Revision | `v0.8.0` (`df9e6ff`) |
| Environment | The shipped image in its own Compose project on the reference computer. The hosted demo only for checks that need it, such as a cold start. |
| Time box | 75 minutes, at most 90 |
| Tester | Claude Code, an AI agent, at the request of the maintainer |
| Tools | curl and jq for the API, headless Chrome for the pages, `psql` to confirm balances |
| Data | Synthetic accounts and names only |

## Areas to explore

1. **Amount formats.** Exponents, leading zeros, spaces, signs, and very long numbers, in the form and the API.
2. **Avoiding the checks.** Names that differ from a watchlist entry only by spacing, case, or accents. Destinations that differ from
   an earlier wire only by leading zeros or letter case, for the duplicate check.
3. **Timing.** A wire that waits for approval past its value date. What date the message file then carries.
4. **Paging and filters.** Very large page numbers and unknown statuses, in the pages and the API.
5. **Sessions and roles.** Signing out, an old session after the demo reset, and what the new `VIEWER` role sees in the pages.
6. **Errors.** What an operator sees when something fails: wording, a stack trace, or a blank page.

## Out of scope

Load and speed, which the performance runs cover. Real payment networks and real data. Changes to the code during the session.

## Done when

The time box is used up, or every area has been tried at least once. Each finding is recorded as a bug or a question and triaged
with the [defect lifecycle](../qa/test-plan.md#defect-lifecycle).
