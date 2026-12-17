package com.wirecheck;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static com.wirecheck.DomainRulesTest.problem;

class WireXmlTest {
    private final WireXml xml = new WireXml();
    private static final String MESSAGE = "M00000000";
    private static final String END_TO_END = "E00000000";
    private static final String UETR = "00000000-0000-4000-8000-000000000001";
    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");

    @Test
    void writesAndValidatesEscapedTeachingXml() {
        String document = outbound("Fixture <creditor>");
        assertThat(document).contains("urn:wirecheck:teaching:pacs.008", "Fixture &lt;creditor&gt;",
                "<MsgId>" + MESSAGE + "</MsgId>", "<EndToEndId>" + END_TO_END + "</EndToEndId><UETR>" + UETR + "</UETR>",
                "<IntrBkSttlmAmt Ccy=\"CAD\">50.00</IntrBkSttlmAmt>", "<IntrBkSttlmDt>2026-12-15</IntrBkSttlmDt>");
    }

    @Test
    void acceptsOnlyTheSimulatedSettlementAndRejectionReports() {
        assertThat(xml.statusReport(statusMessage(MESSAGE, END_TO_END, "ACSC")).target()).isEqualTo(WireStatus.SETTLED);
        assertThat(xml.statusReport(statusMessage(MESSAGE, END_TO_END, "RJCT")).target()).isEqualTo(WireStatus.REJECTED);
        problem("INVALID_XML", () -> xml.statusReport(statusMessage(MESSAGE, END_TO_END, "ACCP")));
        problem("INVALID_XML", () -> xml.statusReport("<!DOCTYPE Document>" + statusMessage(MESSAGE, END_TO_END, "ACSC")));
        problem("INVALID_XML", () -> xml.statusReport(statusMessage(MESSAGE, END_TO_END, "ACSC").replace(
                "urn:wirecheck:teaching:pacs.002", "urn:other")));
    }

    @Test
    void parsesReturnedAmountCurrencyAndReferences() {
        var returned = xml.returnReport(returnMessage(MESSAGE, END_TO_END, "50.00", "CAD"));
        assertThat(returned.amount()).isEqualByComparingTo("50.00");
        assertThat(returned.currency()).isEqualTo("CAD");
        assertThat(returned.reason()).isEqualTo("FIXTURE");
        assertThat(returned.messageId()).isEqualTo(MESSAGE);
        assertThat(returned.endToEndId()).isEqualTo(END_TO_END);
        problem("INVALID_XML", () -> xml.returnReport(returnMessage(MESSAGE, END_TO_END, "0", "CAD")));
    }

    static String statusMessage(String messageId, String endToEnd, String status) {
        return """
                <Document xmlns="urn:wirecheck:teaching:pacs.002"><FIToFIPmtStsRpt>
                  <OrgnlMsgId>%s</OrgnlMsgId><OrgnlEndToEndId>%s</OrgnlEndToEndId><TxSts>%s</TxSts>
                </FIToFIPmtStsRpt></Document>
                """.formatted(messageId, endToEnd, status);
    }

    static String returnMessage(String messageId, String endToEnd, String amount, String currency) {
        return """
                <Document xmlns="urn:wirecheck:teaching:pacs.004"><PmtRtr>
                  <OrgnlMsgId>%s</OrgnlMsgId><OrgnlEndToEndId>%s</OrgnlEndToEndId>
                  <RtrdIntrBkSttlmAmt Ccy="%s">%s</RtrdIntrBkSttlmAmt><ReturnReason>FIXTURE</ReturnReason>
                </PmtRtr></Document>
                """.formatted(messageId, endToEnd, currency, amount);
    }

    private String outbound(String creditor) {
        UUID accountId = DomainRulesTest.CAD_ACCOUNT;
        var payment = new WireRequest(accountId, creditor, "000", "00001", "00000002", null, null,
                new BigDecimal("50.00"), "CAD", "Synthetic");
        var account = new Account(accountId, "000", "00001", "00000001", "MHB Fixture", "CAD",
                BigDecimal.ZERO, BigDecimal.ZERO, "ACTIVE");
        return xml.creditTransfer(new Wire(UUID.fromString(UETR), "", MESSAGE, END_TO_END, payment,
                LocalDate.parse("2026-12-15"), WireStatus.APPROVED, null, false, false, "maker", null,
                NOW, NOW, 2, null), account, NOW);
    }
}
