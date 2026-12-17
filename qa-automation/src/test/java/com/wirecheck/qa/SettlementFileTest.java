package com.wirecheck.qa;

import com.wirecheck.qa.utils.Copybook;
import com.wirecheck.qa.utils.Copybook.Row;
import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.response.Response;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static com.wirecheck.qa.SettlementChecks.*;
import static org.hamcrest.Matchers.equalTo;
import static org.testng.Assert.*;

/** Generates settlement files on demand and reads them through the copybook. Each test uses its own business date. */
public class SettlementFileTest {
    /** Every settlement and return in a period, from the append-only audit events. */
    private static final String MOVEMENTS = """
            SELECT CASE e.to_status WHEN 'SETTLED' THEN concat_ws('|', 'D', w.message_id, w.end_to_end_id, w.id,
                    a.institution, a.transit, a.account_number,
                    coalesce(w.creditor_bic, w.creditor_institution || w.creditor_transit),
                    coalesce(w.creditor_iban, w.creditor_account), w.currency, w.amount, to_char(w.value_date, 'YYYYMMDD'),
                    to_char(e.occurred_at AT TIME ZONE 'UTC', 'YYYYMMDDHH24MISS'))
                ELSE concat_ws('|', 'R', w.end_to_end_id, w.id, to_char(w.value_date, 'YYYYMMDD'), a.institution, a.transit, a.account_number, w.currency, w.amount,
                    replace(e.reason, 'PACS004_RETURNED | ', ''), to_char(e.occurred_at AT TIME ZONE 'UTC', 'YYYYMMDDHH24MISS')) END
            FROM wire_events e JOIN wires w ON w.id = e.wire_id JOIN accounts a ON a.id = w.debtor_account_id
            WHERE e.to_status IN ('SETTLED', 'RETURNED') AND e.occurred_at >= ?::timestamptz AND e.occurred_at < ?::timestamptz
            """;
    private static final String LEDGER = """
            SELECT concat_ws('|', a.account_number, sum(CASE e.to_status WHEN 'SETTLED' THEN w.amount ELSE -w.amount END))
            FROM wire_events e JOIN wires w ON w.id = e.wire_id JOIN accounts a ON a.id = w.debtor_account_id
            WHERE e.to_status IN ('SETTLED', 'RETURNED') AND e.occurred_at >= ?::timestamptz AND e.occurred_at < ?::timestamptz
            GROUP BY a.account_number
            """;
    private ApiClient api;
    private Fixtures fixtures;

    @BeforeClass(alwaysRun = true)
    public void configure() {
        api = new ApiClient(ApiEnvironment.load());
        fixtures = new Fixtures(api);
    }

    @AfterMethod(alwaysRun = true)
    public void resetClock() {
        fixtures.resetClock();
    }

    @Test(groups = {"api", "regression"})
    public void reconcilesEachMovementWithTheDatabaseAndItsMessage() throws SQLException {
        fixtures.freeze(Instant.parse("2026-09-14T15:00:00Z"));
        String cad = fixtures.account();
        var named = domestic(cad, "250.40");
        named.put("creditorName", "Fixture " + "N".repeat(132));
        var accented = domestic(cad, "0.01");
        accented.put("creditorName", "Fixture Éloïse");
        var settled = List.of(release(domestic(cad, "100.10")), release(named), release(accented),
                release(domestic(cad, "10000.01")), release(international(fixtures.account("500.00", "USD", "ACTIVE"))));
        settled.forEach(this::settle);

        release(domestic(cad, "7.00"));
        Response rejected = release(domestic(cad, "8.00"));
        api.iso(COMPLIANCE, "pacs002", status(rejected, "RJCT")).then().spec(json(200, "wire")).body("status", equalTo("REJECTED"));
        Response returned = release(domestic(cad, "9.00"));
        settle(returned);
        giveBack(returned, "9.00", "AC04");

        fixtures.freeze(Instant.parse("2026-09-15T02:00:00Z"));
        SettlementFile file = fixtures.settlementFile("2026-09-14");
        assertEquals(file.header().text("HDR-FILE-ID"), "WIRESETL");
        assertEquals(file.header().text("HDR-BUSINESS-DATE"), "20260914");
        assertEquals(file.header().text("HDR-CREATED-AT"), "20260915020000");
        assertControls(file);
        var net = netByAccount(file);
        assertEquals(describe(net), query(LEDGER, "2026-09-11T19:00:00Z", "2026-09-14T19:00:00Z"));
        assertEquals(file.returns().size(), 1);
        // The returned 9.00 is in the hash total twice: once as a detail and once as a return.
        assertMoney(file.trailer().number("TRL-HASH-TOTAL"), new BigDecimal("10393.52"), "Hash total");
        assertEquals(describe(file), query(MOVEMENTS, "2026-09-11T19:00:00Z", "2026-09-14T19:00:00Z"));
        assertReturned(file, returned, "AC04");
        assertReturnsLinkToTheirDetails(file);
        assertMatchesPacs008(detail(file, returned), api.pacs008(returned.path("id")));

        BigDecimal paid = net.get(detail(file, returned).text("DTL-DEBTOR-ACCOUNT"));
        assertMoney(paid, new BigDecimal("10350.52"), "Net movement");
        // The released wire of 7.00 has left the account and has not settled yet.
        fixtures.assertBalances(cad, new BigDecimal("30000.00").subtract(paid).subtract(new BigDecimal("7.00")).toPlainString(), "0.00");
        for (Response wire : settled) {
            if (wire != settled.get(2)) assertMatchesPacs008(detail(file, wire), api.pacs008(wire.path("id")));
        }
        assertEquals(detail(file, settled.get(2)).text("DTL-CREDITOR-NAME"), "Fixture Eloise", "Accents are removed");
    }

    /** Halifax is three hours behind UTC on these dates, so the 16:00 cutoff is 19:00 UTC. */
    @DataProvider
    Object[][] returnsAfterCutoff() {
        return new Object[][]{
                {"2026-09-22T13:00:00Z", "2026-09-22T21:00:00Z", "2026-09-21", "2026-09-22", "2026-09-23"}, // Tuesday 10:00 and 18:00
                {"2026-09-18T15:00:00Z", "2026-09-18T19:00:00Z", "2026-09-17", "2026-09-18", "2026-09-21"}}; // Friday 12:00 and at cutoff
    }

    @Test(groups = {"api", "regression"}, dataProvider = "returnsAfterCutoff")
    public void writesAReturnAfterCutoffToTheNextFile(String settledAt, String returnedAt, String previousDate,
                                                     String firstDate, String nextDate) throws SQLException {
        fixtures.freeze(Instant.parse(settledAt));
        String debtor = fixtures.account("500.00", "CAD", "ACTIVE");
        Response wire = release(domestic(debtor, "123.45"));
        settle(wire);
        fixtures.freeze(Instant.parse(returnedAt));
        giveBack(wire, "123.45", "MD07");

        // Both files are written at 23:00 Halifax on the second date, after the return.
        fixtures.freeze(Instant.parse(nextDate + "T19:00:00Z").plus(Duration.ofHours(7)));
        SettlementFile first = fixtures.settlementFile(firstDate);
        SettlementFile next = fixtures.settlementFile(nextDate);
        for (SettlementFile file : List.of(first, next)) {
            assertControls(file);
            assertMoney(file.trailer().number("TRL-HASH-TOTAL"), new BigDecimal("123.45"), "Hash total");
        }
        assertEquals(first.details().size(), 1);
        assertTrue(first.returns().isEmpty());
        assertTrue(next.details().isEmpty());
        assertEquals(next.returns().size(), 1);
        assertEquals(assertReturned(next, wire, "MD07").text("RTN-ORIGINAL-FILE-DATE"), firstDate.replace("-", ""));
        assertReturnsLinkToTheirDetails(first, next);
        assertEquals(describe(next), query(MOVEMENTS, firstDate + "T19:00:00Z", nextDate + "T19:00:00Z"));

        String account = detail(first, wire).text("DTL-DEBTOR-ACCOUNT");
        assertMoney(netByAccount(next).get(account), new BigDecimal("-123.45"), "Net movement of the second file");
        assertEquals(describe(netByAccount(first, next)), query(LEDGER, previousDate + "T19:00:00Z", nextDate + "T19:00:00Z"));
        assertMoney(netByAccount(first, next).get(account), BigDecimal.ZERO, "Net movement over both files");
        fixtures.assertBalances(debtor, "500.00", "0.00");
    }

    @Test(groups = {"api", "regression"})
    public void writesOnlyAHeaderAndTrailerForADayWithoutSettlements() {
        fixtures.freeze(Instant.parse("2026-09-15T18:59:59Z"));
        fixtures.requestSettlementFile("2026-09-15").then().statusCode(409);
        fixtures.freeze(Instant.parse("2026-09-15T19:00:00Z"));
        SettlementFile file = fixtures.settlementFile("2026-09-15");
        assertTrue(file.details().isEmpty());
        assertTrue(file.returns().isEmpty());
        assertEquals(file.header().text("HDR-BUSINESS-DATE"), "20260915");
        assertControls(file);
        assertMoney(file.trailer().number("TRL-HASH-TOTAL"), BigDecimal.ZERO, "Hash total");
        fixtures.requestSettlementFile("2026-09-13").then().statusCode(409);
    }

    @Test(groups = {"api", "regression"})
    public void keepsTheHashTotalExactBeyondA32BitNumberOfCents() {
        fixtures.freeze(Instant.parse("2026-09-16T15:00:00Z"));
        // 45 wires of 1,000,000.00 make 4,500,000,000 cents. A 32-bit total would wrap to 205,032,704, which looks valid.
        for (int account = 0; account < 5; account++) {
            String debtor = fixtures.account("9000000.00", "CAD", "ACTIVE");
            for (int wire = 0; wire < 9; wire++) settle(release(domestic(debtor, "1000000.00")));
        }
        fixtures.freeze(Instant.parse("2026-09-17T02:00:00Z"));
        SettlementFile file = fixtures.settlementFile("2026-09-16");
        assertControls(file);
        assertMoney(file.trailer().number("TRL-HASH-TOTAL"), new BigDecimal("45000000.00"), "Hash total");
    }

    @Test(groups = {"api", "regression"})
    public void refusesADamagedFileAndAnUnsupportedCopybook() {
        fixtures.freeze(Instant.parse("2026-09-17T15:00:00Z"));
        Response wire = release(domestic(fixtures.account(), "12.34"));
        settle(wire);
        giveBack(wire, "12.34", "FIXTURE");
        fixtures.freeze(Instant.parse("2026-09-18T02:00:00Z"));
        String file = new String(fixtures.requestSettlementFile("2026-09-17").asByteArray(), StandardCharsets.ISO_8859_1);
        assertEquals(SettlementFile.parse(bytes(file)).details().size(), 1);
        assertEquals(SettlementFile.parse(bytes(file)).returns().size(), 1);

        String[] lines = file.split("\n");
        String reordered = String.join("\n", lines[0], lines[2], lines[1], lines[3]) + "\n";
        assertThrows(IllegalArgumentException.class, () -> SettlementFile.parse(bytes(reordered)));
        assertThrows(IllegalArgumentException.class, () -> SettlementFile.parse(bytes(file.replace("FIXTURE ", " FIXTURE"))));
        String shifted = lines[1].charAt(0) + " " + lines[1].substring(1, lines[1].length() - 1);
        assertThrows(IllegalArgumentException.class, () -> SettlementFile.parse(bytes(file.replace(lines[1], shifted))));
        assertThrows(IllegalArgumentException.class, () -> SettlementFile.parse(bytes(file.replace(lines[1], lines[1].substring(1)))));
        assertThrows(IllegalArgumentException.class, () -> SettlementFile.parse(bytes(file.replace(lines[1], "X" + lines[1].substring(1)))));
        assertThrows(IllegalArgumentException.class, () -> SettlementFile.parse(bytes(lines[0] + "\n" + lines[1] + "\n")));
        assertThrows(IllegalArgumentException.class, () -> Copybook.parse("""
                       01  SAMPLE.
                           05  SAMPLE-TYPE    PIC X(01).
                               88  SAMPLE-OK  VALUE 'S'.
                           05  SAMPLE-AMOUNT  PIC S9(04) COMP.
                """));
    }

    private Response release(Map<String, Object> payment) {
        Response wire = fixtures.create(payment);
        if ("PENDING_APPROVAL".equals(wire.path("status"))) {
            api.action(CHECKER, wire.path("id"), "approve").then().spec(json(200, "wire"));
        }
        api.action(CHECKER, wire.path("id"), "release").then().spec(json(200, "wire")).body("status", equalTo("RELEASED"));
        return wire;
    }

    private void settle(Response wire) {
        api.iso(COMPLIANCE, "pacs002", status(wire, "ACSC")).then().spec(json(200, "wire")).body("status", equalTo("SETTLED"));
    }

    private void giveBack(Response wire, String amount, String reasonCode) {
        api.iso(COMPLIANCE, "pacs004", returned(wire, amount, reasonCode)).then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));
    }

    private static List<String> describe(SettlementFile file) {
        return Stream.concat(file.details().stream().map(SettlementFileTest::describeDetail),
                file.returns().stream().map(SettlementFileTest::describeReturn)).sorted().toList();
    }

    private static List<String> describe(Map<String, BigDecimal> net) {
        return net.entrySet().stream().map(entry -> entry.getKey() + "|" + entry.getValue().toPlainString()).sorted().toList();
    }

    private static String describeReturn(Row row) {
        return String.join("|", "R", row.text("RTN-ORIGINAL-END-TO-END"), row.text("RTN-ORIGINAL-UETR"), row.text("RTN-ORIGINAL-VALUE-DATE"), row.text("RTN-DEBTOR-INSTITUTION"),
                row.text("RTN-DEBTOR-TRANSIT"), row.text("RTN-DEBTOR-ACCOUNT"), row.text("RTN-CURRENCY"),
                row.number("RTN-AMOUNT").toPlainString(), row.text("RTN-REASON-CODE"), row.text("RTN-RETURNED-AT"));
    }

    private static String describeDetail(Row row) {
        return String.join("|", "D", row.text("DTL-MESSAGE-ID"), row.text("DTL-END-TO-END-ID"), row.text("DTL-UETR"), row.text("DTL-DEBTOR-INSTITUTION"),
                row.text("DTL-DEBTOR-TRANSIT"), row.text("DTL-DEBTOR-ACCOUNT"), row.text("DTL-CREDITOR-ROUTING"),
                row.text("DTL-CREDITOR-ACCOUNT"), row.text("DTL-CURRENCY"), row.number("DTL-AMOUNT").toPlainString(),
                row.text("DTL-VALUE-DATE"), row.text("DTL-SETTLED-AT"));
    }

    /** Reads the tables directly, so an error in the service's own query cannot hide. */
    private static List<String> query(String sql, String from, String to) throws SQLException {
        try (var connection = DriverManager.getConnection(System.getenv("SPRING_DATASOURCE_URL"),
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
             var query = connection.prepareStatement(sql)) {
            query.setString(1, from);
            query.setString(2, to);
            var rows = new ArrayList<String>();
            try (var result = query.executeQuery()) {
                while (result.next()) rows.add(result.getString(1));
            }
            return rows.stream().sorted().toList();
        }
    }

    private static byte[] bytes(String file) {
        return file.getBytes(StandardCharsets.ISO_8859_1);
    }
}
