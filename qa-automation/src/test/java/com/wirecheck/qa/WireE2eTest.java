package com.wirecheck.qa;

import com.wirecheck.qa.ApiEnvironment.Role;
import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.path.xml.XmlPath;
import io.restassured.response.Response;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static io.restassured.matcher.RestAssuredMatchers.matchesXsdInClasspath;
import static org.hamcrest.Matchers.equalTo;
import static org.testng.Assert.*;

/** Complete journeys against the shipped image. They use seeded accounts and no QA fixture routes. */
public class WireE2eTest {
    static final String CAD_ACCOUNT = "00000000-0000-4000-8000-000000000101";
    static final String USD_ACCOUNT = "00000000-0000-4000-8000-000000000102";
    private final List<Browser> sessions = new ArrayList<>();
    private ApiEnvironment environment;
    private ApiClient api;
    private Fixtures fixtures;

    @BeforeClass(alwaysRun = true)
    public void configure() {
        environment = ApiEnvironment.load();
        api = new ApiClient(environment);
        fixtures = new Fixtures(api);
    }

    @AfterMethod(alwaysRun = true)
    public void closeSessions() {
        sessions.forEach(Browser::close);
        sessions.clear();
    }

    @Test(groups = "e2e")
    public void wireMovesFromEntryToReturnAcrossThreeRoles() {
        BigDecimal opening = available(CAD_ACCOUNT);
        BigDecimal reserved = reserved(CAD_ACCOUNT);
        BigDecimal amount = new BigDecimal("12500.00");

        var makerView = new NewWirePage(signedIn(MAKER)).open()
                .domesticWire(CAD_ACCOUNT, amount.toPlainString(), "Fixture End To End").submit();
        String id = makerView.id();
        assertEquals(makerView.status(), "PENDING_APPROVAL");
        assertMoney(available(CAD_ACCOUNT), opening);

        var checkerView = new WirePage(signedIn(CHECKER)).open(id).act("approve-wire");
        assertEquals(checkerView.status(), "APPROVED");
        assertMoney(available(CAD_ACCOUNT), opening.subtract(amount));
        assertMoney(reserved(CAD_ACCOUNT), reserved.add(amount));
        assertEquals(checkerView.act("release-wire").status(), "RELEASED");
        assertMoney(reserved(CAD_ACCOUNT), reserved);
        assertEquals(checkerView.xml(), api.pacs008(id).asString().strip(), "The page must show the stored message file");

        Response wire = api.wire(id);
        api.iso(COMPLIANCE, "pacs002", status(wire, "ACSC")).then().spec(json(200, "wire")).body("status", equalTo("SETTLED"));
        var complianceView = new WirePage(signedIn(COMPLIANCE)).open(id);
        assertEquals(complianceView.status(), "SETTLED");
        assertMoney(available(CAD_ACCOUNT), opening.subtract(amount));

        String returned = returned(wire, amount.toPlainString());
        for (int attempt = 0; attempt < 2; attempt++) {
            api.iso(COMPLIANCE, "pacs004", returned).then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));
        }
        assertMoney(available(CAD_ACCOUNT), opening);
        assertMoney(reserved(CAD_ACCOUNT), reserved);
        assertEquals(complianceView.open(id).history(), List.of("RECEIVED", "VALIDATED", "PENDING_APPROVAL",
                "APPROVED", "RELEASED", "SETTLED", "RETURNED"));
        assertEquals(api.events(id).jsonPath().getList("actor", String.class),
                List.of("maker", "maker", "maker", "checker", "checker", "compliance", "compliance"));
    }

    @Test(groups = "e2e")
    public void pacs008MessagesReconcileWithAccountMovements() throws IOException {
        BigDecimal cad = available(CAD_ACCOUNT);
        BigDecimal usd = available(USD_ACCOUNT);
        var wires = List.of(fixtures.create(domestic(CAD_ACCOUNT, "100.10")), fixtures.create(domestic(CAD_ACCOUNT, "10000.01")),
                fixtures.create(domestic(CAD_ACCOUNT, "250.40")), fixtures.create(international(USD_ACCOUNT)));
        api.action(CHECKER, wires.get(1).path("id"), "approve").then().spec(json(200, "wire"));

        Path folder = Path.of(System.getProperty("wirecheck.api.reports", "target"), "pacs008-messages");
        Files.createDirectories(folder);
        var references = new HashSet<String>();
        BigDecimal cadInFiles = BigDecimal.ZERO;
        BigDecimal usdInFiles = BigDecimal.ZERO;
        for (Response wire : wires) {
            api.action(CHECKER, wire.path("id"), "release").then().spec(json(200, "wire"));
            Response file = api.pacs008(wire.path("id"));
            file.then().statusCode(200).body(matchesXsdInClasspath("iso/pacs008.xsd"));
            Files.writeString(folder.resolve(wire.path("messageId") + ".xml"), file.asString());
            XmlPath xml = file.xmlPath().setRootPath("Document.FIToFICstmrCdtTrf");
            BigDecimal amount = new BigDecimal(xml.getString("CdtTrfTxInf.IntrBkSttlmAmt"));
            assertEquals(xml.getString("GrpHdr.MsgId"), wire.<String>path("messageId"));
            assertEquals(xml.getString("CdtTrfTxInf.EndToEndId"), wire.<String>path("endToEndId"));
            assertEquals(xml.getString("CdtTrfTxInf.UETR"), wire.<String>path("id"));
            assertEquals(xml.getString("CdtTrfTxInf.IntrBkSttlmDt"), wire.<String>path("valueDate"));
            assertEquals(xml.getString("CdtTrfTxInf.IntrBkSttlmAmt.@Ccy"), wire.<String>path("currency"));
            assertEquals(xml.getString("CdtTrfTxInf.Cdtr.Nm"), wire.<String>path("creditorName"));
            assertMoney(amount, new BigDecimal(wire.jsonPath().getString("amount")));
            assertTrue(references.add(xml.getString("GrpHdr.MsgId")), "Each file needs its own message ID");
            if ("CAD".equals(wire.path("currency"))) cadInFiles = cadInFiles.add(amount);
            else usdInFiles = usdInFiles.add(amount);
        }
        assertMoney(cadInFiles, new BigDecimal("10350.51"));
        assertMoney(cad.subtract(available(CAD_ACCOUNT)), cadInFiles);
        assertMoney(usd.subtract(available(USD_ACCOUNT)), usdInFiles);

        // Settle three, reject one, and return the large one. Only 100.10 CAD and 25.00 USD stay debited.
        var outcomes = Map.of(0, "ACSC", 1, "ACSC", 2, "RJCT", 3, "ACSC");
        outcomes.forEach((index, outcome) -> api.iso(COMPLIANCE, "pacs002", status(wires.get(index), outcome))
                .then().spec(json(200, "wire")).body("status", equalTo("ACSC".equals(outcome) ? "SETTLED" : "REJECTED")));
        api.iso(COMPLIANCE, "pacs004", returned(wires.get(1), "10000.01")).then().spec(json(200, "wire"));
        assertMoney(cad.subtract(available(CAD_ACCOUNT)), new BigDecimal("100.10"));
        assertMoney(usd.subtract(available(USD_ACCOUNT)), new BigDecimal("25.00"));
    }

    @Test(groups = "e2e")
    public void servesTheOperatorPagesWithoutQaRoutes() {
        Browser browser = signedIn(CHECKER);
        assertEquals(new WireListPage(browser).openQueue("approval-queue-link").heading(), "Approval queue");
        browser.open("/qa-fixtures/accounts");
        assertTrue(browser.bodyText().contains("The page does not exist."), "QA fixture routes must not be deployed");
        // ET-01 found raw JSON and the Spring Boot whitelabel page here (WC-D-009). The 403 page needs the real error dispatch.
        browser.open("/wires/new");
        assertTrue(browser.bodyText().contains("Your role cannot open this page."), "A checker sees a readable 403 page");
        browser.open("/wires?status=FOO");
        assertTrue(browser.bodyText().contains("The address has a value this page cannot read."), "A bad filter shows a page");
    }

    /** Reads the files that the scheduled job wrote in the shipped image. The release script provides them. */
    @Test(groups = "settlement-job")
    public void scheduledJobWritesEachMovementToExactlyOneFile() throws IOException {
        Response wire = api.wire(System.getProperty("settlement.wire"));
        wire.then().spec(json(200, "wire")).body("status", equalTo("SETTLED"));
        Response returned = api.wire(System.getProperty("settlement.returned"));
        returned.then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));
        var found = new ArrayList<SettlementFile>();
        String previous = "";
        try (var paths = Files.list(Path.of(System.getProperty("settlement.files")))) {
            for (Path path : paths.sorted().toList()) {
                SettlementFile file = SettlementFile.parse(Files.readAllBytes(path));
                SettlementChecks.assertControls(file);
                String date = file.header().text("HDR-BUSINESS-DATE");
                assertEquals(path.getFileName().toString(), "WIRESETL.D" + date + ".dat");
                assertTrue(date.compareTo(previous) > 0);
                previous = date;
                if (!file.details().isEmpty() || !file.returns().isEmpty()) found.add(file);
            }
        }
        assertEquals(found.size(), 1, "Files with a movement");
        SettlementFile file = found.getFirst();
        assertEquals(file.details().size(), 2);
        assertEquals(file.returns().size(), 1);
        for (Response settled : List.of(wire, returned)) {
            SettlementChecks.assertMatchesPacs008(SettlementChecks.detail(file, settled), api.pacs008(settled.path("id")));
        }
        SettlementChecks.assertReturned(file, returned, "FIXTURE");
        SettlementChecks.assertReturnsLinkToTheirDetails(file);
    }

    private BigDecimal available(String account) {
        return new BigDecimal(api.account(account).jsonPath().getString("availableBalance"));
    }

    private BigDecimal reserved(String account) {
        return new BigDecimal(api.account(account).jsonPath().getString("reservedBalance"));
    }

    private static void assertMoney(BigDecimal actual, BigDecimal expected) {
        assertEquals(actual.compareTo(expected), 0, "Amount is " + actual + ", expected " + expected);
    }

    private Browser signedIn(Role role) {
        Browser browser = new Browser(environment.origin());
        sessions.add(browser);
        new LoginPage(browser).open().signIn(environment.credentials(role));
        return browser;
    }
}
