package com.wirecheck.qa;

import com.wirecheck.qa.ApiEnvironment.Role;
import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.response.Response;
import org.testng.IHookCallBack;
import org.testng.IHookable;
import org.testng.ITestResult;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static org.testng.Assert.*;

/** Operator journeys in headless Chrome. The API client prepares data and checks the stored result. */
public class WireUiTest implements IHookable {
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

    /** Collects evidence while the Allure test is still open and before the sessions close. */
    @Override
    public void run(IHookCallBack callback, ITestResult result) {
        callback.runTestMethod(result);
        if (result.getThrowable() != null) {
            for (int index = 0; index < sessions.size(); index++) {
                sessions.get(index).attachEvidence("Session " + (index + 1));
            }
        }
    }

    @AfterMethod(alwaysRun = true)
    public void closeSessions() {
        sessions.forEach(Browser::close);
        sessions.clear();
    }

    @Test(groups = "ui")
    public void signsInAndOutAndRefusesAWrongPassword() {
        Browser browser = browser();
        browser.open("/wires");
        assertEquals(browser.path(), "/login", "An anonymous visitor must sign in first");
        var login = new LoginPage(browser).submit(environment.credentials(MAKER).username(), "wrong-fixture-password");
        assertEquals(login.error(), "The username or password was incorrect.");
        var list = login.signIn(environment.credentials(MAKER));
        assertEquals(list.heading(), "Wires");
        assertEquals(list.signedInUser(), environment.credentials(MAKER).username());
        browser.follow("logout");
        browser.open("/wires");
        assertEquals(browser.path(), "/login", "Signing out must end the session");
    }

    @DataProvider
    Object[][] roleNavigation() {
        return new Object[][]{
                {MAKER, List.of("new-wire-link"), List.of("/wires/approval-queue", "/wires/compliance-queue")},
                {CHECKER, List.of("approval-queue-link"), List.of("/wires/new", "/wires/compliance-queue")},
                {COMPLIANCE, List.of("compliance-queue-link"), List.of("/wires/new", "/wires/approval-queue")}
        };
    }

    @Test(groups = "ui", dataProvider = "roleNavigation")
    public void showsAndAllowsOnlyThePagesForEachRole(Role role, List<String> links, List<String> forbidden) {
        Browser browser = signedIn(role);
        var offered = List.of("new-wire-link", "approval-queue-link", "compliance-queue-link").stream()
                .filter(browser::shows).toList();
        assertEquals(offered, links);
        for (String path : forbidden) {
            browser.open(path);
            assertTrue(browser.bodyText().contains("Your role cannot open this page."), role + " must not open " + path);
        }
    }

    @Test(groups = "ui")
    public void marksAnInvalidAmountKeepsTheEntryAndAcceptsTheCorrection() {
        String debtor = fixtures.account();
        Browser browser = signedIn(MAKER);
        var form = new NewWirePage(browser).open().domesticWire(debtor, "bad", "Fixture Browser Creditor").submitInvalid();
        assertEquals(form.errorFor("wire-amount", "amount"), "Enter the amount in digits, such as 1250.00.");
        assertEquals(form.value("creditor-name"), "Fixture Browser Creditor");
        assertEquals(form.value("debtor-account"), debtor);
        fixtures.assertBalances(debtor, "30000.00", "0.00");
        var wire = form.type("wire-amount", "125.00").submit();
        assertEquals(wire.status(), "APPROVED");
        fixtures.assertBalances(debtor, "29875.00", "125.00");
    }

    @Test(groups = "ui")
    public void switchesRoutingTabsAndSubmitsAnInternationalWire() {
        String debtor = fixtures.account("500.00", "USD", "ACTIVE");
        Browser maker = signedIn(MAKER);
        var form = new NewWirePage(maker).open();
        assertTrue(form.offers("creditor-transit") && !form.offers("creditor-bic"), "Domestic fields only");
        form.international();
        assertTrue(form.offers("creditor-bic") && !form.offers("creditor-transit"), "International fields only");
        form.domestic().international().debtor(debtor).currency("USD").type("creditor-name", "Fixture Overseas Creditor")
                .type("creditor-bic", "MHBXZZ00").type("creditor-iban", "GB56ZZZZ00000000000001")
                .type("wire-amount", "25.00").type("wire-purpose", "Synthetic browser transfer").submitInvalid();
        assertEquals(form.errorFor("creditor-iban", "creditorIban"), "Enter an IBAN with valid check digits.");
        String id = form.type("creditor-iban", "GB56ZZZZ00000000000000").submit().id();
        var released = new WirePage(signedIn(CHECKER)).open(id).act("release-wire");
        assertEquals(released.status(), "RELEASED");
        assertTrue(released.xml().contains("<BICFI>MHBXZZ00</BICFI>"), "The page must show the released XML");
    }

    @Test(groups = "ui")
    public void separatesMakerAndCheckerFromEntryToRelease() {
        String debtor = fixtures.account();
        Browser makerBrowser = signedIn(MAKER);
        var makerView = new NewWirePage(makerBrowser).open().domesticWire(debtor, "10000.01", "Fixture Dual Control").submit();
        String id = makerView.id();
        assertEquals(makerView.status(), "PENDING_APPROVAL");
        assertFalse(makerView.offers("approve-wire"), "The maker must not see the approval action");

        Browser checkerBrowser = signedIn(CHECKER);
        var queue = new WireListPage(checkerBrowser).openQueue("approval-queue-link");
        assertEquals(queue.heading(), "Approval queue");
        assertTrue(queue.references().contains(reference(id)), "The wire must be in the approval queue");
        var checkerView = new WirePage(checkerBrowser).open(id);
        assertFalse(checkerView.offers("release-wire"), "Release must wait for approval");
        checkerView.act("approve-wire");
        assertEquals(checkerView.status(), "APPROVED");
        assertEquals(checkerView.approvedBy(), environment.credentials(CHECKER).username());
        fixtures.assertBalances(debtor, "19999.99", "10000.01");
        checkerView.act("release-wire");
        assertTrue(checkerView.xml().contains("<EndToEndId>" + reference(id) + "</EndToEndId>"));
        assertEquals(checkerView.history(), List.of("RECEIVED", "VALIDATED", "PENDING_APPROVAL", "APPROVED", "RELEASED"));
        assertEquals(checkerView.history(), api.events(id).jsonPath().getList("toStatus", String.class),
                "The page and the API must show the same audit history");
        fixtures.assertBalances(debtor, "19999.99", "0.00");
        assertEquals(makerView.open(id).status(), "RELEASED");
    }

    @Test(groups = "ui")
    public void explainsAnActionThatIsNoLongerAvailable() {
        String debtor = fixtures.account();
        String id = fixtures.create(domestic(debtor, "11000.00")).path("id");
        var stale = new WirePage(signedIn(CHECKER)).open(id);
        api.reject(id, "Synthetic rejection").then().statusCode(200);
        stale.act("approve-wire");
        assertEquals(stale.actionError(), "This action is unavailable while the wire is REJECTED.");
        assertEquals(stale.status(), "REJECTED");
        assertFalse(stale.offers("approve-wire"));
        fixtures.assertBalances(debtor, "30000.00", "0.00");
    }

    @Test(groups = "ui")
    public void letsOnlyTheMakerConfirmASuspectedDuplicate() {
        String debtor = fixtures.account();
        var payment = domestic(debtor, "12.00");
        fixtures.create(payment);
        String id = fixtures.create(payment).path("id");
        var checkerView = new WirePage(signedIn(CHECKER)).open(id);
        assertEquals(checkerView.duplicateFlag(), "Suspected duplicate requires confirmation");
        assertFalse(checkerView.offers("confirm-duplicate") || checkerView.offers("release-wire"));
        var makerView = new WirePage(signedIn(MAKER)).open(id).act("confirm-duplicate");
        assertEquals(makerView.status(), "APPROVED");
        assertEquals(makerView.duplicateFlag(), "Suspected duplicate confirmed");
        assertFalse(makerView.offers("confirm-duplicate"));
        fixtures.assertBalances(debtor, "29976.00", "24.00");
    }

    @DataProvider
    Object[][] holdDecisions() {
        return new Object[][]{
                {"clear-hold", "PENDING_APPROVAL", "COMPLIANCE_CLEARED | Synthetic browser review"},
                {"reject-hold", "REJECTED", "COMPLIANCE_REJECTED | Synthetic browser review"}
        };
    }

    @Test(groups = "ui", dataProvider = "holdDecisions")
    public void decidesAHoldFromTheComplianceQueue(String action, String status, String reason) {
        String debtor = fixtures.account();
        var payment = domestic(debtor, "11000.00");
        payment.put("creditorName", "Fixture Screening Match");
        String id = fixtures.create(payment).path("id");
        Browser browser = signedIn(COMPLIANCE);
        var queue = new WireListPage(browser).openQueue("compliance-queue-link");
        assertEquals(queue.heading(), "Compliance hold queue");
        assertTrue(queue.references().contains(reference(id)), "The wire must be in the hold queue");
        var wire = new WirePage(browser).open(id).decideHold(action, "Synthetic browser review");
        assertEquals(wire.status(), status);
        assertTrue(api.events(id).jsonPath().getList("reason", String.class).contains(reason));
        assertFalse(wire.offers("clear-hold") || wire.offers("approve-wire"));
        fixtures.assertBalances(debtor, "30000.00", "0.00");
    }

    @Test(groups = "ui")
    public void keepsTheStatusFilterWhilePaging() {
        String debtor = fixtures.account("1500000.00", "CAD", "ACTIVE");
        fixtures.create(domestic(debtor, "1.00"));
        for (int index = 0; index < 21; index++) fixtures.create(domestic(debtor, "11000.00"));
        var list = new WireListPage(signedIn(CHECKER)).filter("PENDING_APPROVAL");
        var first = list.references();
        assertEquals(first.size(), 20);
        assertEquals(new HashSet<>(list.statuses()), Set.of("PENDING_APPROVAL"));
        list.next();
        assertEquals(list.pageNumber(), "Page 2");
        assertEquals(new HashSet<>(list.statuses()), Set.of("PENDING_APPROVAL"));
        assertTrue(Collections.disjoint(first, list.references()), "Pages must not repeat wires");
        assertEquals(list.previous().references(), first);
    }

    @Test(groups = "ui")
    public void carriesAReleasedWireIntoTheNightlySettlementFile() {
        fixtures.freeze(Instant.parse("2026-09-14T15:00:00Z"));
        try {
            String debtor = fixtures.account();
            Response wire = fixtures.create(domestic(debtor, "9876.54"));
            var checkerView = new WirePage(signedIn(CHECKER)).open(wire.path("id")).act("release-wire");
            assertEquals(checkerView.status(), "RELEASED");
            api.iso(COMPLIANCE, "pacs002", status(wire, "ACSC")).then().spec(json(200, "wire"));
            assertEquals(checkerView.open(wire.path("id")).status(), "SETTLED");

            fixtures.freeze(Instant.parse("2026-09-15T02:00:00Z"));
            SettlementFile file = fixtures.settlementFile("2026-09-14");
            SettlementChecks.assertControls(file);
            assertEquals(file.details().size(), 1);
            SettlementChecks.assertMatchesPacs008(SettlementChecks.detail(file, wire), api.pacs008(wire.path("id")));
            SettlementChecks.assertMoney(file.trailer().number("TRL-HASH-TOTAL"), new BigDecimal("9876.54"), "Hash total");
            fixtures.assertBalances(debtor, "20123.46", "0.00");
        } finally {
            fixtures.resetClock();
        }
    }

    private String reference(String id) {
        Response wire = api.wire(id);
        return wire.path("endToEndId");
    }

    private Browser browser() {
        Browser browser = new Browser(environment.origin());
        sessions.add(browser);
        return browser;
    }

    private Browser signedIn(Role role) {
        Browser browser = browser();
        new LoginPage(browser).open().signIn(environment.credentials(role));
        return browser;
    }
}
