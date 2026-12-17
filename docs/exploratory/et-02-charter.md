# ET-02 charter: names, approvals, and dates as a person sees them

**Explore** screening, independent approval, value dates, and returns in the live demo,
**with** a real browser, two separate browser sessions, Swagger UI for the messages, and a local copy for the settlement file,
**to discover** what ET-01 could not: how the pages behave for a person, names that a real screening team would worry about,
and timing that only a real clock shows.

| Item | Plan |
| --- | --- |
| Revision | The code of `v0.9.0` (`c6fe45a`). Each push to `main` redeploys the demo, so `/actuator/info` may name a later commit. Record it, and check that `git diff --stat v0.9.0 <commit> -- wire-service Dockerfile` is empty. |
| Environment | The [live demo](https://wirecheck.onrender.com) on the Render free tier. A local Compose copy of the same tag for area 4 only. |
| Time box | 60 minutes |
| Tester | The maintainer |
| Browsers | Two separate sessions: two browsers, or one normal and one private window. Record names and versions. |
| Tools | The operator pages, [Swagger UI](https://wirecheck.onrender.com/swagger-ui/index.html) with a token for `pacs.002` and `pacs.004`, the [message examples](../domain/messages.md), and the [settlement file layout](../domain/settlement-file.md) |
| Data | The published demo users and synthetic names only. No real person, company, or account. |

## Before the session

- **Pick the time.** The cutoff is 16:00 in Halifax and cannot be moved in the live demo. Start at 15:40 Halifax time on a
  business day, so area 3 runs across 16:00. The strongest days are the ones before a long break: Thursday,
  December 24, 2026 rolls to Tuesday, December 29, and Thursday, December 31 rolls to Monday, January 4, 2027.
- **Wake the demo.** Open the health page about five minutes early. A sleeping app takes about 90 seconds to start.
- **Mind the reset.** The demo resets at 08:17 UTC every night. Anything created earlier in the day is still there, and
  other visitors may have added wires.
- **Start the local copy** for area 4 from the same tag, with the settlement job set to run every minute:
  `git checkout v0.9.0`, then add `WIRECHECK_SETTLEMENT_CRON=0 * * * * *` to `.env` and run `docker compose up -d --build`.
  The job writes a date only after its 16:00 cutoff.
- **Use a new destination account for each wire.** The duplicate check flags the same debtor, destination, amount, and
  currency within 24 hours, and in ET-01 that hid the screening result.

## Areas and suggested times

| Time | Area |
| --- | --- |
| 15:40 to 15:45 | Setup: sign in both sessions, note the revision and the browsers |
| 15:45 to 16:05 | 3. Value date and cutoff, across 16:00 |
| 16:05 to 16:20 | 2. Maker and checker in two sessions |
| 16:20 to 16:30 | 1. Screening names |
| 16:30 to 16:40 | 4. Settlement file after returns, local copy |

### 1. Screening names

The live watchlist has one synthetic entry, `Fixture Screening Match`. Since `v0.9.0`, case, accents, spacing,
punctuation, and character forms no longer avoid it. Try what a sanctions analyst would still worry about:

- **Suffixes and prefixes.** `Ltd`, `Inc.`, `LLC`, `S.A.`, `GmbH`, `The`, and a trailing branch or city name.
- **Word order.** `Match Screening Fixture`, `Screening Match, Fixture`, and initials such as `F. Screening Match`.
- **Transliterations and look-alikes.** Letters from Cyrillic or Greek that look Latin, such as Cyrillic `і` or `е`,
  and spellings a transliteration could produce, such as `Phixture`.
- **Joined or split words.** `FixtureScreening Match` and `Fix ture Screening Match`.

For each name, record whether the wire was held and how the compliance queue shows it. Extra words are a known limit
([ET-01 Q2](et-01-session.md#findings-and-triage)): judge which ones matter most, rather than only confirming that they pass.

### 2. Maker and checker in two sessions

Sign in as `maker` in one session and `checker` in the other. Use wires over `10000.00` so that they need a checker.

- The checker approves from a page that was opened before the maker changed or another action moved the wire.
- Approve or release twice quickly, and use the back button after a release.
- Sign out in one session while the other is part way through a form or an action.
- Switch roles in the same session, and try a page of the other role from a bookmark or the history.
- Watch what each session shows about the other's changes without a reload.

### 3. Value date and cutoff

Watch the clock. Record the time of each action to the second.

- Create wires at about 15:59 and just after 16:00, and compare their value dates in the list, the detail, and the `pacs.008`.
- Create a large wire before 16:00 and have the checker approve and release it after 16:00. Since `v0.9.0`, a release
  after the value date moves the wire to the current one. Decide whether that is what an operator would expect, and
  whether the page explains it.
- Approve before 16:00 and release after it.
- Read the value date that the pages show for the day before a holiday or a weekend.

### 4. Settlement file after returns

The live demo lists files at `GET /api/v1/settlement-files` but does not serve their contents, writes them only when the
app is awake at 23:00, and deletes them at the nightly reset. Read the contents in the local copy instead.

- In the local copy, settle a wire with `pacs.002` `ACSC`, then return it with `pacs.004`, all before 16:00 if the
  session allows. Return another one after 16:00.
- After 16:00, read the files with `docker compose exec app ls /data/settlement` and
  `docker compose exec app cat /data/settlement/WIRESETL.D<date>.dat`.
- Check each record against the layout: details, returns, the trailer totals, and which file holds a return made
  after the cutoff.
- In the live demo, check that the wire timeline and the account balances tell the same story as the messages.

## Out of scope

Load and speed. Changes to the code during the session. Real names, real banks, and real account numbers.

## Done when

The 60 minutes are used. Areas not reached are recorded under coverage, with the reason. Each finding is recorded as a
bug or a question and triaged with the [defect lifecycle](../qa/test-plan.md#defect-lifecycle).

## Session notes template

Copy this section into `et-02-session.md` when the session starts. Leave it empty until then.

### Session

| Item | Actual |
| --- | --- |
| Revision from `/actuator/info` | |
| Local copy revision | |
| Browsers and versions | |
| Date | |
| Start and end, Halifax time | |
| Time used | |
| Tester | |

### Timeline

| Time | Area | Action | Result |
| --- | --- | --- | --- |
| | | | |

### Observations

#### 1. Screening names

#### 2. Maker and checker in two sessions

#### 3. Value date and cutoff

#### 4. Settlement file after returns

### Bugs

| ID | Finding | Steps to reproduce | Severity and priority | Decision |
| --- | --- | --- | --- | --- |
| | | | | |

### Questions

| ID | Question | Who decides | Decision |
| --- | --- | --- | --- |
| | | | |

### Coverage

| Area | Planned | Tried | Not tried, and why |
| --- | --- | --- | --- |
| 1. Screening names | | | |
| 2. Maker and checker in two sessions | | | |
| 3. Value date and cutoff | | | |
| 4. Settlement file after returns | | | |
