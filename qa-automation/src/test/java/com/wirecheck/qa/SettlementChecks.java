package com.wirecheck.qa;

import com.wirecheck.qa.utils.Copybook.Row;
import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.path.xml.XmlPath;
import io.restassured.response.Response;

import java.math.BigDecimal;

import static org.testng.Assert.assertEquals;

/** Checks shared by the settlement file tests and the browser journey. */
final class SettlementChecks {
    private SettlementChecks() {}

    /** Sequence numbers, record count, and hash total must agree with the details. */
    static void assertControls(SettlementFile file) {
        BigDecimal total = BigDecimal.ZERO;
        for (int index = 0; index < file.details().size(); index++) {
            assertMoney(file.details().get(index).number("DTL-SEQUENCE"), BigDecimal.valueOf(index + 1L), "Sequence");
            total = total.add(file.details().get(index).number("DTL-AMOUNT"));
        }
        assertMoney(file.trailer().number("TRL-RECORD-COUNT"), BigDecimal.valueOf(file.details().size()), "Record count");
        assertMoney(file.trailer().number("TRL-HASH-TOTAL"), total, "Hash total");
    }

    static Row detail(SettlementFile file, Response wire) {
        var matches = file.details().stream().filter(row -> row.text("DTL-MESSAGE-ID").equals(wire.path("messageId"))).toList();
        assertEquals(matches.size(), 1, "Details for " + wire.path("messageId"));
        return matches.getFirst();
    }

    /** The pacs.008 is the instruction that was sent. The settlement detail must describe the same payment. */
    static void assertMatchesPacs008(Row detail, Response message) {
        message.then().statusCode(200);
        XmlPath xml = message.xmlPath().setRootPath("Document.FIToFICstmrCdtTrf");
        assertEquals(detail.text("DTL-MESSAGE-ID"), xml.getString("GrpHdr.MsgId"));
        assertEquals(detail.text("DTL-END-TO-END-ID"), xml.getString("CdtTrfTxInf.EndToEndId"));
        assertMoney(detail.number("DTL-AMOUNT"), new BigDecimal(xml.getString("CdtTrfTxInf.IntrBkSttlmAmt")), "Amount");
        assertEquals(detail.text("DTL-CURRENCY"), xml.getString("CdtTrfTxInf.IntrBkSttlmAmt.@Ccy"));
        assertEquals(detail.text("DTL-VALUE-DATE"), xml.getString("CdtTrfTxInf.IntrBkSttlmDt").replace("-", ""));
        assertEquals(detail.text("DTL-CREDITOR-NAME"), xml.getString("CdtTrfTxInf.Cdtr.Nm"));
        assertEquals(detail.text("DTL-DEBTOR-INSTITUTION"), xml.getString("CdtTrfTxInf.DbtrAgt.Institution"));
        assertEquals(detail.text("DTL-DEBTOR-TRANSIT"), xml.getString("CdtTrfTxInf.DbtrAgt.Transit"));
        assertEquals(detail.text("DTL-DEBTOR-ACCOUNT"), xml.getString("CdtTrfTxInf.Dbtr.Acct"));
        assertEquals(detail.text("DTL-CREDITOR-ROUTING"), xml.getString("CdtTrfTxInf.CdtrAgt.Institution")
                + xml.getString("CdtTrfTxInf.CdtrAgt.Transit") + xml.getString("CdtTrfTxInf.CdtrAgt.BICFI"));
        assertEquals(detail.text("DTL-CREDITOR-ACCOUNT"), xml.getString("CdtTrfTxInf.Cdtr.Acct"));
    }

    static void assertMoney(BigDecimal actual, BigDecimal expected, String what) {
        assertEquals(actual.compareTo(expected), 0, what + " is " + actual + ", expected " + expected + ".");
    }
}
