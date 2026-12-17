# Nightly settlement file

WireCheck writes one fixed-width file for each business date. It lists the wires
that settled and the wires that were returned, in the style of a mainframe batch feed. The layout is in the COBOL copybook
[WIRESETL.cpy](../../wire-service/src/main/resources/copybook/WIRESETL.cpy), which is the
contract for anyone who reads the file.

## Records

Every record is 400 ASCII bytes followed by a line feed. The first character gives the type.

| Type | Count | Contents |
| --- | --- | --- |
| `H` header | One | File ID `WIRESETL`, business date, and creation time |
| `D` detail | One per settlement | Sequence number, references, UETR, debtor, creditor, currency, amount, value date, and settlement time |
| `R` return | One per return, after the details | Sequence number, original end-to-end ID, UETR, and value date, the original file date, credited account, currency, amount, return reason code, and return time |
| `T` trailer | One | Number of details, number of returns, and the hash total |

- Amounts are in cents, right aligned and padded with zeros. `0000000010010` is 100.10.
- Text is left aligned and padded with spaces. Accents are removed, and any other
  character outside ASCII becomes `?`, so each character is one byte.
- Timestamps are in UTC. Business and value dates are Halifax dates.
- Sequence numbers run on from the details to the returns.
- The hash total adds every detail and every return, including CAD and USD together. A return is
  added, not subtracted. The total only proves that no record was lost or changed, and it is not a sum of money.
- The UETR is the wire ID, which is a random version 4 UUID. The `pacs.008` message has the same value.
- The reason code is the `ReturnReason` from the `pacs.004` message.
- The original file date of a return is the business date of the file that holds its detail. To link
  the two records, open that file and find the detail with the same UETR.
- The writer stops with an error if a value does not fit its field. It never cuts a value short.

The record below is shortened to show the first fields of a detail:

```text
D0000001M26dc507d47f6424e9b0095fe919a4296  E26dc507d47f6424e9b0095fe919a4296  26dc507d-47f6-424e-9b00-95fe919a4296...
```

## Which movements are in a file

A file covers the time from the previous business day's cutoff up to its own cutoff, at 16:00
in Halifax. A wire that settles at 16:00 on the Friday before Labour Day is in Tuesday's file.

Settlements and returns follow the same rule, each by its own time:

| Settled | Returned | Records |
| --- | --- | --- |
| Monday 10:00 | Monday 15:00 | `D` and `R` in Monday's file |
| Monday 10:00 | Monday 18:00, before the file is written | `D` in Monday's file and `R` in Tuesday's file |
| Monday 10:00 | Wednesday 11:00 | `D` in Monday's file and `R` in Wednesday's file |

Every movement is therefore in exactly one file, and the content does not depend on when the job runs.
For each account, the details less the returns equal the net movement in the audit events for the same period.
A wire that settles and is returned in the same period nets to zero.

A day without settlements or returns still gets a file, with a header and trailer only.

## When files are written

| Setting | Default | Use |
| --- | --- | --- |
| `WIRECHECK_SETTLEMENT_CRON` | `0 0 23 * * *` | Spring schedule in Halifax time. `-` turns the job off. |
| `WIRECHECK_SETTLEMENT_DIRECTORY` | `settlement-files`, or `/data/settlement` in the image | Where the files are saved. Compose keeps them in the `settlement` volume. |

Files are named `WIRESETL.D20260702.dat`. Each run writes every closed business date after the
latest file, so a missed night is caught up on the next run. A file that exists is never
rewritten. Keep the files when you move or rebuild the service. If the directory is empty, the
job starts again from the first settlement and writes the same movements.

Files written by `v0.6.0` have 350-byte records without UETRs or returns. The upgrade leaves them as they are,
and the new layout starts with the next file. Files written by `v0.6.1` have returns without the original dates.

Run the job in one instance only. Two instances that share a directory could both write the same date.

To copy the files from a Compose stack:

```bash
docker compose cp app:/data/settlement ./settlement-files
```

The [QA bootstrap](../qa/api-automation.md#fixture-boundary) adds a route that writes the file for a chosen
date. The shipped image does not contain that route.
