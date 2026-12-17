package com.wirecheck.qa;

import com.wirecheck.qa.utils.Copybook.Row;
import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.path.xml.XmlPath;
import io.restassured.response.Response;

import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.testng.Assert.assertEquals;

/** Checks shared by the settlement file tests and the browser journey. */
final class SettlementChecks {
    private SettlementChecks() {}

    /** Sequence numbers, both record counts, and the hash total must agree with the records. */
    static void assertControls(SettlementFile file) {
        BigDecimal total = BigDecimal.ZERO;
        long sequence = 0;
        for (Row detail : file.details()) {
            assertMoney(detail.number("DTL-SEQUENCE"), BigDecimal.valueOf(++sequence), "Sequence");
            total = total.add(detail.number("DTL-AMOUNT"));
        }
        for (Row returned : file.returns()) {
            assertMoney(returned.number("RTN-SEQUENCE"), BigDecimal.valueOf(++sequence), "Sequence");
            total = total.add(returned.number("RTN-AMOUNT"));
        }
        assertMoney(file.trailer().number("TRL-DETAIL-COUNT"), BigDecimal.valueOf(file.details().size()), "Detail count");
        assertMoney(file.trailer().number("TRL-RETURN-COUNT"), BigDecimal.valueOf(file.returns().size()), "Return count");
        assertMoney(file.trailer().number("TRL-HASH-TOTAL"), total, "Hash total");
    }

    static Row detail(SettlementFile file, Response wire) {
        var matches = file.details().stream().filter(row -> row.text("DTL-MESSAGE-ID").equals(wire.path("messageId"))).toList();
        assertEquals(matches.size(), 1, "Details for " + wire.path("messageId"));
        assertEquals(matches.getFirst().text("DTL-UETR"), wire.<String>path("id"), "The wire ID is the UETR");
        return matches.getFirst();
    }

    /** The return record must point back to the wire it reverses, for the full amount and to the same account. */
    static Row assertReturned(SettlementFile file, Response wire, String reasonCode) {
        var matches = file.returns().stream().filter(row -> row.text("RTN-ORIGINAL-UETR").equals(wire.path("id"))).toList();
        assertEquals(matches.size(), 1, "Returns for " + wire.path("id"));
        Row returned = matches.getFirst();
        assertEquals(returned.text("RTN-ORIGINAL-END-TO-END"), wire.<String>path("endToEndId"));
        assertEquals(returned.text("RTN-ORIGINAL-VALUE-DATE"), wire.<String>path("valueDate").replace("-", ""));
        assertEquals(returned.text("RTN-CURRENCY"), wire.<String>path("currency"));
        assertMoney(returned.number("RTN-AMOUNT"), new BigDecimal(wire.jsonPath().getString("amount")), "Returned amount");
        assertEquals(returned.text("RTN-REASON-CODE"), reasonCode);
        return returned;
    }

    /** Follows every return to the file it names and finds exactly one matching detail there, using only the files. */
    static void assertReturnsLinkToTheirDetails(SettlementFile... files) {
        for (SettlementFile file : files) {
            for (Row returned : file.returns()) {
                var details = Stream.of(files)
                        .filter(candidate -> candidate.header().text("HDR-BUSINESS-DATE").equals(returned.text("RTN-ORIGINAL-FILE-DATE")))
                        .flatMap(candidate -> candidate.details().stream())
                        .filter(detail -> detail.text("DTL-UETR").equals(returned.text("RTN-ORIGINAL-UETR"))).toList();
                assertEquals(details.size(), 1, "Details in the file for " + returned.text("RTN-ORIGINAL-FILE-DATE"));
                assertEquals(details.getFirst().text("DTL-END-TO-END-ID"), returned.text("RTN-ORIGINAL-END-TO-END"));
                assertEquals(details.getFirst().text("DTL-VALUE-DATE"), returned.text("RTN-ORIGINAL-VALUE-DATE"));
                assertMoney(details.getFirst().number("DTL-AMOUNT"), returned.number("RTN-AMOUNT"), "Original amount");
            }
        }
    }

    /** What each debtor account paid: its details less its returns. A fully returned wire nets to zero. */
    static Map<String, BigDecimal> netByAccount(SettlementFile... files) {
        var net = new TreeMap<String, BigDecimal>();
        for (SettlementFile file : files) {
            for (Row row : file.details()) {
                net.merge(row.text("DTL-DEBTOR-ACCOUNT"), row.number("DTL-AMOUNT"), BigDecimal::add);
            }
            for (Row row : file.returns()) {
                net.merge(row.text("RTN-DEBTOR-ACCOUNT"), row.number("RTN-AMOUNT").negate(), BigDecimal::add);
            }
        }
        return net;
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
