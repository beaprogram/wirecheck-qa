# Nightly settlement file

WireCheck writes one fixed-width file for each business date. It lists the wires
that settled, in the style of a mainframe batch feed. The layout is in the COBOL copybook
[WIRESETL.cpy](../../wire-service/src/main/resources/copybook/WIRESETL.cpy), which is the
contract for anyone who reads the file.

## Records

Every record is 350 ASCII bytes followed by a line feed. The first character gives the type.

| Type | Count | Contents |
| --- | --- | --- |
| `H` header | One | File ID `WIRESETL`, business date, and creation time |
| `D` detail | One per settled wire | Sequence number, references, debtor, creditor, currency, amount, value date, and settlement time |
| `T` trailer | One | Number of detail records and the hash total |

- Amounts are in cents, right aligned and padded with zeros. `0000000010010` is 100.10.
- Text is left aligned and padded with spaces. Accents are removed, and any other
  character outside ASCII becomes `?`, so each character is one byte.
- Timestamps are in UTC. Business and value dates are Halifax dates.
- The hash total adds every amount, including CAD and USD together. It only proves that
  no record was lost or changed, and it is not a sum of money.
- The writer stops with an error if a value does not fit its field. It never cuts a value short.

The record below is shortened to show the first fields of a detail:

```text
D0000001M26dc507d47f6424e9b0095fe919a4296  E26dc507d47f6424e9b0095fe919a4296  00000001...
```

## Which wires are in a file

A file covers the time from the previous business day's cutoff up to its own cutoff, at 16:00
in Halifax. A wire that settles at 16:00 on the Friday before Labour Day is in Tuesday's file.

The file lists wires that are `SETTLED` when it is written. A wire that was returned before
then is left out. A return after that does not change the file.

A day without settlements still gets a file, with a header and trailer only.

## When files are written

| Setting | Default | Use |
| --- | --- | --- |
| `WIRECHECK_SETTLEMENT_CRON` | `0 0 23 * * *` | Spring schedule in Halifax time. `-` turns the job off. |
| `WIRECHECK_SETTLEMENT_DIRECTORY` | `settlement-files`, or `/data/settlement` in the image | Where the files are saved. Compose keeps them in the `settlement` volume. |

Files are named `WIRESETL.D20260702.dat`. Each run writes every closed business date after the
latest file, so a missed night is caught up on the next run. A file that exists is never
rewritten. Keep the files when you move or rebuild the service. If the directory is empty, the
job starts again from the first settlement and leaves out wires that have since been returned.

Run the job in one instance only. Two instances that share a directory could both write the same date.

To copy the files from a Compose stack:

```bash
docker compose cp app:/data/settlement ./settlement-files
```

The [QA bootstrap](../qa/api-automation.md#fixture-boundary) adds a route that writes the file for a chosen
date. The shipped image does not contain that route.
