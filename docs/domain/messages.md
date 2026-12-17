# WireCheck teaching messages

WireCheck's XML is modelled on ISO 20022. Its schemas are simplified teaching subsets with WireCheck namespaces. All message data is synthetic.

| Message | Service behaviour | Schema |
| --- | --- | --- |
| Credit transfer | Generated and validated on release. Read it using `GET /api/v1/wires/{id}/pacs008`. | [pacs008.xsd](../../wire-service/src/main/resources/iso/pacs008.xsd) |
| Status report | `ACSC` settles a released wire. `RJCT` rejects a released wire and restores its debited funds. | [pacs002.xsd](../../wire-service/src/main/resources/iso/pacs002.xsd) |
| Payment return | Reverses the full amount of a settled wire in the same currency. | [pacs004.xsd](../../wire-service/src/main/resources/iso/pacs004.xsd) |

The credit transfer also carries a UETR, the unique reference that follows a payment from end to end. WireCheck uses the wire ID, which is a random version 4 UUID. Wires released before `v0.6.1` have no `UETR` element in their stored message.

The status report and return must reference the original wire by both message ID and end-to-end ID. The application checks the prior state and records the movement and audit entry in the same database transaction. A repeated settlement or matched return has no additional balance effect.

## Settle and return a released wire

In the examples below, set `wire_id` to a released wire UUID. The returned amount and currency come from the API. Run the commands with curl and jq.

```bash
wire_id=REPLACE_WITH_RELEASED_WIRE_UUID
wire_base=http://127.0.0.1:8096/api/v1
token=$(curl -fsS -H 'Content-Type: application/json' \
  -d '{"username":"compliance","password":"WireCheck-Demo-Only!"}' \
  http://127.0.0.1:8096/api/auth/token | jq -r .accessToken)
wire_json=$(curl -fsS -H "Authorization: Bearer $token" "$wire_base/wires/$wire_id")
wire_msg=$(printf '%s' "$wire_json" | jq -r '.messageId')
wire_e2e=$(printf '%s' "$wire_json" | jq -r '.endToEndId')
wire_amount=$(printf '%s' "$wire_json" | jq -r '.amount')
wire_currency=$(printf '%s' "$wire_json" | jq -r '.currency')

curl -fsS -H "Authorization: Bearer $token" \
  -H 'Content-Type: application/xml' --data-binary @- "$wire_base/iso/pacs002" <<EOF_STATUS
<Document xmlns="urn:wirecheck:teaching:pacs.002">
  <FIToFIPmtStsRpt>
    <OrgnlMsgId>$wire_msg</OrgnlMsgId>
    <OrgnlEndToEndId>$wire_e2e</OrgnlEndToEndId>
    <TxSts>ACSC</TxSts>
  </FIToFIPmtStsRpt>
</Document>
EOF_STATUS

curl -fsS -H "Authorization: Bearer $token" \
  -H 'Content-Type: application/xml' --data-binary @- "$wire_base/iso/pacs004" <<EOF_RETURN
<Document xmlns="urn:wirecheck:teaching:pacs.004">
  <PmtRtr>
    <OrgnlMsgId>$wire_msg</OrgnlMsgId>
    <OrgnlEndToEndId>$wire_e2e</OrgnlEndToEndId>
    <RtrdIntrBkSttlmAmt Ccy="$wire_currency">$wire_amount</RtrdIntrBkSttlmAmt>
    <ReturnReason>FIXTURE</ReturnReason>
  </PmtRtr>
</Document>
EOF_RETURN
```
