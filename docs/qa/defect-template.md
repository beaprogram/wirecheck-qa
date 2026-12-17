# WC-D-___ Short description

| Field | Value |
| --- | --- |
| Status | Open, in progress, ready for retest, verified, or reopened |
| Severity | Blocker, critical, major, or minor |
| Priority | P1 to P3, with the point by which it needs a fix |
| Affected revision | Commit, build ID, or identified pre-commit working copy |
| Environment | App and test runner, database, OS or runner image |
| Requirement and case | Requirement ID and linked case ID |
| Fix commit | Commit SHA after the fix is available |
| Retest revision | Commit or build ID that was checked |

## Preconditions and synthetic data

Record the role, initial state, relevant clock, routing fixture, and account
balances. Use synthetic IDs and redact auth headers and runtime credentials.

## Reproduction

1. Start from the recorded revision and environment.
2. Run the smallest reproducible command or action sequence.
3. Capture the response, state, balances, or build output as applicable.

## Expected and observed

Describe the intended contract and the exact difference seen in the failing
run. Attach the relevant evidence excerpt and the exact command.

## Triage

Explain the severity and priority. State who or what is affected, and whether
the unmodified release can reach the failure.

## Root cause and fix

Explain the implementation issue and the code or configuration change.
Reference the fix commit and related test.

## Retest and adjacent checks

Record the retest command, result, and evidence. Include adjacent cases that
could regress and any remaining gaps.
