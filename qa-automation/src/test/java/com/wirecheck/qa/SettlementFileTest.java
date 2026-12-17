package com.wirecheck.qa;

import com.wirecheck.qa.utils.Copybook;
import com.wirecheck.qa.utils.Copybook.Row;
import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.response.Response;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static com.wirecheck.qa.SettlementChecks.*;
import static org.hamcrest.Matchers.equalTo;
import static org.testng.Assert.*;

/** Generates settlement files on demand and reads them through the copybook. Each test uses its own business date. */
public class SettlementFileTest {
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
    public void reconcilesEachSettledWireWithTheDatabaseAndItsPacs008() throws SQLException {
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
        api.iso(COMPLIANCE, "pacs004", returned(returned, "9.00")).then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));

        fixtures.freeze(Instant.parse("2026-09-15T02:00:00Z"));
        SettlementFile file = fixtures.settlementFile("2026-09-14");
        assertEquals(file.header().text("HDR-FILE-ID"), "WIRESETL");
        assertEquals(file.header().text("HDR-BUSINESS-DATE"), "20260914");
        assertEquals(file.header().text("HDR-CREATED-AT"), "20260915020000");
        assertControls(file);
        assertMoney(file.trailer().number("TRL-HASH-TOTAL"), new BigDecimal("10375.52"), "Hash total");
        assertEquals(describe(file), settledInDatabase("2026-09-11T19:00:00Z", "2026-09-14T19:00:00Z"));
        for (Response wire : settled) {
            if (wire != settled.get(2)) assertMatchesPacs008(detail(file, wire), api.pacs008(wire.path("id")));
        }
        assertEquals(detail(file, settled.get(2)).text("DTL-CREDITOR-NAME"), "Fixture Eloise", "Accents are removed");
    }

    @Test(groups = {"api", "regression"})
    public void writesOnlyAHeaderAndTrailerForADayWithoutSettlements() {
        fixtures.freeze(Instant.parse("2026-09-15T18:59:59Z"));
        fixtures.requestSettlementFile("2026-09-15").then().statusCode(409);
        fixtures.freeze(Instant.parse("2026-09-15T19:00:00Z"));
        SettlementFile file = fixtures.settlementFile("2026-09-15");
        assertTrue(file.details().isEmpty());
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
        settle(release(domestic(fixtures.account(), "12.34")));
        fixtures.freeze(Instant.parse("2026-09-18T02:00:00Z"));
        String file = new String(fixtures.requestSettlementFile("2026-09-17").asByteArray(), StandardCharsets.ISO_8859_1);
        assertEquals(SettlementFile.parse(bytes(file)).details().size(), 1);

        String[] lines = file.split("\n");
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

    private static List<String> describe(SettlementFile file) {
        return file.details().stream().map(SettlementFileTest::describe).sorted().toList();
    }

    private static String describe(Row row) {
        return String.join("|", row.text("DTL-MESSAGE-ID"), row.text("DTL-END-TO-END-ID"), row.text("DTL-DEBTOR-INSTITUTION"),
                row.text("DTL-DEBTOR-TRANSIT"), row.text("DTL-DEBTOR-ACCOUNT"), row.text("DTL-CREDITOR-ROUTING"),
                row.text("DTL-CREDITOR-ACCOUNT"), row.text("DTL-CURRENCY"), row.number("DTL-AMOUNT").toPlainString(),
                row.text("DTL-VALUE-DATE"), row.text("DTL-SETTLED-AT"));
    }

    /** Reads the tables directly, so an error in the service's own query cannot hide. */
    private static List<String> settledInDatabase(String from, String to) throws SQLException {
        try (var connection = DriverManager.getConnection(System.getenv("SPRING_DATASOURCE_URL"),
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
             var query = connection.prepareStatement("""
                     SELECT concat_ws('|', w.message_id, w.end_to_end_id, a.institution, a.transit, a.account_number,
                         coalesce(w.creditor_bic, w.creditor_institution || w.creditor_transit),
                         coalesce(w.creditor_iban, w.creditor_account), w.currency, w.amount, to_char(w.value_date, 'YYYYMMDD'),
                         to_char((SELECT max(e.occurred_at) FROM wire_events e WHERE e.wire_id = w.id) AT TIME ZONE 'UTC', 'YYYYMMDDHH24MISS'))
                     FROM wires w JOIN accounts a ON a.id = w.debtor_account_id
                     WHERE w.status = 'SETTLED' AND w.updated_at >= ?::timestamptz AND w.updated_at < ?::timestamptz
                     """)) {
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
