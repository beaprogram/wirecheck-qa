# WC-D-003 Database constraint violations surface as HTTP 500

| Field | Value |
| --- | --- |
| Status | Verified |
| Severity | Minor |
| Priority | P2, fix before the browser suite |
| Affected revision | `7bf0e67` and earlier |
| Environment | Java 21, Spring Boot 3.5.16, PostgreSQL 16.16, macOS with Colima |
| Requirement and case | SYS-02 with BR-05, [WC-16](../qa/test-cases.md#dates-approvals-and-duplicates) and [WC-36](../qa/test-cases.md#screening-xml-concurrency-and-interfaces) |
| Fix commit | `3a17b27` `fix(api): map constraint violations to business errors` |
| Retest revision | `aff4b84` `test(api): cover rescreening before approval and release` |

## Preconditions and synthetic data

The database enforces some rules a second time. For example,
`CHECK (approved_by IS DISTINCT FROM created_by)` prevents self-approval.
The defect appears only when an application check is missing or wrong and the
database stops the change instead. The reproduction removes the application's
self-approval check in a separate copy of the source.

Use a synthetic CAD account with `30000.00` available and the QA dual-role user,
who has both the maker and checker roles.

## Reproduction

1. Copy the affected revision and remove the self-approval check, as shown under
   bug 2 in the [planted-bug check](../evidence/phase4-mutation-check.md).
2. Run `./scripts/run-api-tests.sh full` in the copy.
3. Review the scenario "Holding both roles does not allow self-approval". The
   dual-role user submits a wire for `10000.01` CAD and then tries to approve it.

## Expected and observed

| | Expected | Observed |
| --- | --- | --- |
| Status | A 4xx business error | HTTP 500 |
| Content type | `application/problem+json` | `application/json` |
| Reason code | Present | Missing |
| Wire and balances | Unchanged | The failed update was not saved |

The HTTP run reported:

```text
java.lang.AssertionError: 5 expectations failed.
Expected status code <403> but was <500>.
```

The application log showed the cause:

```text
org.postgresql.util.PSQLException: ERROR: new row for relation "wires" violates check constraint "wires_check2"
```

## Triage

- **Severity is minor.** The constraint stopped the change, so funds and access
  controls were safe. No request is known to trigger this on the unmodified
  service. Input validation covers the same rules first.
- **Priority is P2.** Any future gap between an application check and a constraint
  would have the same result. A caller could not tell a refused change from an
  outage and might retry it. The fix is small and affects every endpoint.
- **This is not a self-approval defect.** The application check and its
  `SELF_APPROVAL` code work in the released source.

## Root cause and fix

Neither the API error handler nor the operator pages handled Spring's
`DataIntegrityViolationException`, so it reached the default error response.

Both now convert it to a business error:

| Violation | Status | Code |
| --- | --- | --- |
| Unique constraint | 409 | `DATA_CONFLICT` |
| Any other integrity constraint | 422 | `DATA_RULE_VIOLATION` |

The response leaves out the constraint name and SQL. The service logs the full
cause at error level, because each of these responses points to a missing or
incorrect application check. Alert on that log entry, since the 4xx status alone
will not show up as a server error.

Changes are in [ApiProblems](../../wire-service/src/main/java/com/wirecheck/ApiProblems.java),
[WirePages](../../wire-service/src/main/java/com/wirecheck/WirePages.java), and
[WireProblem](../../wire-service/src/main/java/com/wirecheck/WireProblem.java).

## Retest and adjacent checks

`mapsUnexpectedConstraintViolationsToBusinessErrors` in the
[PostgreSQL test](../../wire-service/src/test/java/com/wirecheck/WireServicePostgresTest.java)
adds temporary constraints to a disposable database. It checks both codes over the
API, the operator page, that the constraint name stays out of the response, and
that the wire and balances do not change. It failed before the fix with an
unhandled `DataIntegrityViolationException` and passes after it.

The planted self-approval bug was also rerun against the fixed revision. The same
request now returns:

```text
Expected status code <403> but was <422>.
Expected: SELF_APPROVAL
  Actual: DATA_RULE_VIOLATION
```

The test still fails, as it should, because the specific `SELF_APPROVAL` refusal is
missing in that copy.

**Remaining gap:** the append-only audit trigger raises a different database error,
which this fix does not map. No API or page action updates or deletes audit rows.
