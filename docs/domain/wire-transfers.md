# Wire transfers

WireCheck models payments for Maritime Harbour Bank (MHB), a fictional Canadian bank. All project payment data, account identifiers, and screening names are synthetic. The project's wire messages will be modelled on ISO 20022 with a simplified teaching schema.

## How a wire moves

A wire is an instruction to move funds from one account to another through financial institutions. Domestic Canadian-dollar wires between participating institutions can settle through Lynx, where each settled payment is final between the participants. A cross-border wire can pass through an intermediary when the sending and receiving banks need another institution to complete the route. Settlement between banks and posting funds to the recipient's account are separate events. [Payments Canada on wire settlement](https://www.payments.ca/explainer-lynx-wire-payments-and-payment-confirmation-reference-number) · [Payments Canada on cross-border messages](https://www.payments.ca/sites/default/files/Lynx_ISO_20022_MessageSpecificationCompanionDocumentForCoreMessages.pdf#page=11)

- **Card payment.** A merchant requests authorization from the card issuer through a card network. Clearing and settlement follow the authorization.
- **EFT.** Electronic funds transfer is a broad term. In this comparison, EFT means Canada's automated funds transfers, such as payroll deposits and pre-authorized debits, which typically clear in batches.
- **Interac e-Transfer.** A customer can send money to a recipient identified by an email address or phone number. The notification directs the recipient to deposit the funds unless Autodeposit is enabled. Financial institutions move the money.

[Financial Consumer Agency of Canada on card payments](https://www.canada.ca/en/financial-consumer-agency/services/merchants/overview-card-payment.html) · [Payments Canada on retail batch payments](https://www.payments.ca/payment-industry-canada) · [Interac e-Transfer help](https://www.interac.ca/en/interac-e-transfer-help/)

## Parties and routing

The **debtor** is the sender and the **creditor** is the recipient. The **debtor agent** is the sender's bank, and the **creditor agent** is the recipient's bank. An **intermediary** can pass the payment between agents as part of the route.

Canadian domestic routing uses a three-digit institution number and a five-digit transit number, plus the account number issued by the institution. Preserve leading zeros. An international instruction can identify the receiving institution with a Swift BIC of eight characters, or eleven with a branch identifier. For countries that use IBAN, check the country format and checksum. To check the checksum, move the first four characters to the end, convert letters to numbers from A = 10 through Z = 35, and divide the resulting number by 97. The remainder must be 1. A valid checksum confirms the check digits only. [Government of Canada on account identifiers](https://www.canada.ca/en/public-services-procurement/services/payments-to-from-government/direct-deposit.html) · [Swift BIC](https://www.swift.com/standards/data-standards/bic-business-identifier-code) · [Swift IBAN Registry](https://www.swift.com/standards/data-standards/iban-international-bank-account-number) · [IBAN checksum method](https://www.tcmb.gov.tr/wps/wcm/connect/EN/TCMB%2BEN/Bottom%2BMenu/IBAN/Communique)

## ISO 20022 messages

| Message | Purpose |
| --- | --- |
| `pacs.008` | Sends a customer's credit transfer instruction between financial institutions. |
| `pacs.002` | Reports the status of a prior payment instruction. Read the status itself to distinguish acceptance, settlement, or rejection. |
| `pacs.004` | Returns funds under a new instruction referencing the original payment. |

The message ID identifies the message. The end-to-end ID links records to the same underlying payment. Amount and currency say how much to transfer. Debtor, creditor, and their agents identify the parties. The value date specifies the effective date of the transfer. [ISO 20022 payments message catalogue](https://www.iso20022.org/iso-20022-message-definitions?business-domain%5B0%5D=1&search=pacs.008)

## Cutoff and controls

At MHB, a wire received before 16:00 in `America/Halifax` on a business day gets that day's value date. A wire received at or after 16:00, on a weekend, or on a holiday gets the next business day's date. The value date can therefore differ from when the bank received the instruction or when the recipient sees funds.

- **Maker-checker.** A different user approves a large wire. Independent review reduces the chance that one person's error or unauthorized action releases money.
- **Duplicate detection.** A retry with the same request key should recover the original result. A matching wire with a new key might be a second intended payment, so it needs explicit confirmation.
- **Screening hold.** A possible match pauses release until a reviewer resolves it. WireCheck uses a synthetic watchlist.
- **Return.** If funds from a settled wire need to come back, a linked return records the reason and moves the funds back while preserving the original's history. [Payments Canada on return messaging](https://www.payments.ca/payments-canadas-latest-rule-updates-streamline-operations-and-global-alignment)

## Glossary

| Term | Meaning |
| --- | --- |
| Debtor | Person or organization sending the funds. |
| Creditor | Person or organization receiving the funds. |
| Debtor agent | Financial institution acting for the sender. |
| Creditor agent | Financial institution acting for the recipient. |
| Intermediary | Financial institution that helps route a payment between agents. |
| BIC | Identifier for a financial institution or other business party, optionally including its branch. |
| IBAN | International Bank Account Number in a country-specific format. |
| Message ID | Identifier for one payment message. |
| End-to-end ID | Payment reference carried along the chain. |
| Value date | Effective date assigned to the transfer. |
| Cutoff | Local time when same-day processing closes. |
| Settlement finality | Point at which settlement between participants becomes irrevocable. |
| Maker-checker | Control that separates submission from approval. |
| Idempotency | Handling a retry so it does not create a second payment. |
| Return | New funds movement that references a prior payment and sends money back. |
