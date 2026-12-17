# WC-D-005 The wire form accepts exponents, signs, and other digits as amounts

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Minor |
| Priority | P3, fix before release 1.0 |
| Affected revision | `v0.8.0` (`df9e6ff`) and earlier |
| Environment | The shipped image of `v0.8.0` in Docker Compose, PostgreSQL 16.16, macOS with Colima |
| Requirement and case | BR-01 and SYS-04, [WC-60](../qa/test-cases.md#exploratory-findings) |
| Fix commit | `08fff2d` `fix(pages): plain form amounts and readable error pages` |
| Retest revision | `08fff2d`, [CI run 50176723592](https://github.com/beaprogram/wirecheck-qa/actions/runs/50176723592) on `main` |

## Preconditions and synthetic data

Maker session in the operator pages. Seeded CAD account `00000000-0000-4000-8000-000000000101`. Each wire uses a new
synthetic domestic destination so that the duplicate check does not interfere. Found in [ET-01](../exploratory/et-01-session.md), area 1.

## Reproduction

1. Sign in as `maker` and open **New wire**.
2. Enter a valid domestic route and one of these amounts: `1e2`, `+5`, `.5`, `5.`, `١٠٠` (Arabic-Indic digits), `５０` (full-width digits).
3. Submit the form and read the wire detail.

## Expected and observed

| | Expected | Observed |
| --- | --- | --- |
| Form | The amount field shows an error and keeps the entry | The wire is created |
| `١٠٠` | Refused | Approved for 100.00 CAD |
| `５０` | Refused | Approved for 50.00 CAD |
| `1e2`, `+5`, `.5`, `5.` | Refused | Approved |

## Triage

Minor. The amount that moves is the number the text stands for, so no money is wrong, and the API takes JSON numbers
anyway. But the form says it takes a decimal amount, and an operator who pastes `1e2` would not expect a wire for 100.00.
The rule a person reads should be the rule the form applies.

## Root cause and fix

`WirePages.amount` passed the text straight to `new BigDecimal`, which accepts exponents, a sign, a missing integer or
fraction part, and digits from any script. The fix accepts only ASCII digits with an optional decimal part before
building the number. Scale and range checks stay in `WireValidation`. The error now reads "Enter the amount in digits,
such as 1250.00."

## Retest and adjacent checks

- `WireServicePostgresTest.acceptsOnlyPlainAmountsAndShowsReadablePageErrors` posts each amount above plus `1 000`.
  It failed on `v0.8.0` and passes with the fix.
- The browser suite case WC-37 checks the new wording, and `125.00` is still accepted.
- The API keeps its JSON number rules. ET-01 question Q5 explains why.
