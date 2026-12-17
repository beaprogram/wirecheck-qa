package com.wirecheck.qa;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiClient.problem;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static io.restassured.matcher.RestAssuredMatchers.matchesXsdInClasspath;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.*;
import static org.testng.Assert.*;

public class WireApiTest {
    private ApiEnvironment environment;
    private ApiClient api;
    private Fixtures fixtures;
    private String checker;

    @BeforeClass(alwaysRun = true)
    public void configure() {
        environment = ApiEnvironment.load();
        api = new ApiClient(environment);
        checker = environment.credentials(CHECKER).username();
        fixtures = new Fixtures(api);
    }

    @Test(groups = {"api", "regression", "smoke"})
    public void healthAndDocumentedApiAreReachable() {
        api.anonymous().get("/actuator/health").then().statusCode(200)
                .body(matchesJsonSchemaInClasspath("schemas/health.json"));
        api.anonymous().get("/v3/api-docs").then().statusCode(200)
                .body("paths.'/api/v1/iso/pacs004'.post", notNullValue());
    }

    @Test(groups = {"api", "regression", "smoke"})
    public void createsReadsAndReleasesWithXmlAndAudit() {
        String debtor = fixtures.account();
        Response wire = fixtures.create(domestic(debtor, "10000.00"));
        String id = wire.path("id");
        wire.then().header("Location", endsWith("/api/v1/wires/" + id))
                .body("status", equalTo("APPROVED")).body("debtorAccountId", equalTo(debtor));
        api.wire(id).then().spec(json(200, "wire")).body("id", equalTo(id));
        balances(debtor, "20000.00", "10000.00");
        api.pacs008(id).then().spec(problem(409, "PACS008_UNAVAILABLE"));
        api.action(CHECKER, id, "release").then().spec(json(200, "wire")).body("status", equalTo("RELEASED"));
        api.pacs008(id).then().statusCode(200).contentType(ContentType.XML)
                .body(matchesXsdInClasspath("iso/pacs008.xsd"))
                .body(containsString("<EndToEndId>" + wire.path("endToEndId") + "</EndToEndId>"));
        api.events(id).then().spec(json(200, "events"))
                .body("toStatus", contains("RECEIVED", "VALIDATED", "APPROVED", "RELEASED"));
        balances(debtor, "20000.00", "0.00");
    }

    @Test(groups = {"api", "regression", "smoke"})
    public void replaysSameKeyAndRejectsChangedBody() {
        String debtor = fixtures.account();
        var body = domestic(debtor, "7.00");
        String key = key();
        Response first = api.submit(MAKER, key, body);
        first.then().spec(json(201, "wire"));
        body.put("amount", new BigDecimal("7"));
        api.submit(MAKER, key, body).then().spec(json(200, "wire")).body("id", equalTo(first.path("id")));
        body.put("amount", new BigDecimal("8.00"));
        api.submit(MAKER, key, body).then().spec(problem(409, "IDEMPOTENCY_CONFLICT"));
        balances(debtor, "29993.00", "7.00");
    }

    @DataProvider
    Object[][] invalidDomesticFields() {
        return new Object[][]{
                {"debtorAccountId", null, "REQUIRED_FIELD"},
                {"creditorName", " ", "INVALID_FIELD"},
                {"purpose", null, "INVALID_FIELD"},
                {"amount", BigDecimal.ZERO, "INVALID_AMOUNT"},
                {"amount", new BigDecimal("-0.01"), "INVALID_AMOUNT"},
                {"amount", new BigDecimal("1.001"), "INVALID_AMOUNT"},
                {"amount", new BigDecimal("1000000.01"), "INVALID_AMOUNT"},
                {"currency", "EUR", "UNSUPPORTED_CURRENCY"},
                {"creditorInstitution", "00", "INVALID_INSTITUTION"},
                {"creditorTransit", "0001", "INVALID_TRANSIT"},
                {"creditorAccount", "not-numeric", "INVALID_CREDITOR_ACCOUNT"}
        };
    }

    @Test(groups = {"api", "regression"}, dataProvider = "invalidDomesticFields")
    public void validatesDomesticFieldsAtHttpBoundary(String field, Object value, String code) {
        var body = domestic(fixtures.account(), "25.00");
        body.put(field, value);
        api.submit(MAKER, key(), body).then().spec(problem(400, code)).body("field", equalTo(field));
    }

    @Test(groups = {"api", "regression"})
    public void acceptsAmountBoundsWithAnIndependentCheckerForTheMaximum() {
        String debtor = fixtures.account("2000000", "CAD", "ACTIVE");
        fixtures.create(domestic(debtor, "0.01")).then().body("status", equalTo("APPROVED"));
        String maximum = fixtures.create(domestic(debtor, "1000000.00")).path("id");
        api.wire(maximum).then().spec(json(200, "wire")).body("status", equalTo("PENDING_APPROVAL"));
        api.action(CHECKER, maximum, "approve").then().spec(json(200, "wire"))
                .body("approvedBy", equalTo(checker));
        balances(debtor, "999999.99", "1000000.01");
    }

    @Test(groups = {"api", "regression"})
    public void validatesInternationalRoutingAndReleasesUsd() {
        var body = international(fixtures.account("125.00", "USD", "ACTIVE"));
        body.put("creditorBic", "BADBIC");
        api.submit(MAKER, key(), body).then().spec(problem(400, "INVALID_BIC"));
        body.put("creditorBic", "MHBXZZ00");
        body.put("creditorIban", "GB56ZZZZ00000000000001");
        api.submit(MAKER, key(), body).then().spec(problem(400, "INVALID_IBAN"));
        body.put("creditorIban", "GB56ZZZZ00000000000000");
        body.put("creditorAccount", "000001");
        api.submit(MAKER, key(), body).then().spec(problem(400, "MIXED_ROUTING"));
        body.remove("creditorAccount");
        String id = fixtures.create(body).path("id");
        api.action(CHECKER, id, "release").then().spec(json(200, "wire")).body("currency", equalTo("USD"));
        api.pacs008(id).then().statusCode(200).body(matchesXsdInClasspath("iso/pacs008.xsd"))
                .body(containsString("<BICFI>MHBXZZ00</BICFI>"));
    }

    @Test(groups = {"api", "regression"})
    public void refusesFrozenUnfundedOrCurrencyMismatchedDebits() {
        api.submit(MAKER, key(), domestic(fixtures.account("100.00", "CAD", "FROZEN"), "1.00"))
                .then().spec(problem(409, "ACCOUNT_FROZEN"));
        String limited = fixtures.account("8.00", "CAD", "ACTIVE");
        api.submit(MAKER, key(), domestic(limited, "9.00")).then().spec(problem(409, "INSUFFICIENT_FUNDS"));
        balances(limited, "8.00", "0.00");
        api.submit(MAKER, key(), domestic(fixtures.account("100.00", "USD", "ACTIVE"), "1.00"))
                .then().spec(problem(409, "ACCOUNT_CURRENCY_MISMATCH"));
    }

    @Test(groups = {"api", "regression"})
    public void enforcesRolesAndRejectsMakerApprovalOfOwnWire() {
        String debtor = fixtures.account();
        var body = domestic(debtor, "10000.01");
        Response anonymous = api.anonymous().get("/api/v1/wires");
        anonymous.then().spec(problem(401, "AUTHENTICATION_REQUIRED"));
        assertEquals(anonymous.headers().getValues("WWW-Authenticate"), List.of("Bearer realm=\"WireCheck\"", "Basic realm=\"WireCheck\""));
        api.anonymous().auth().preemptive().basic("maker", "invalid-fixture-password")
                .get("/api/v1/wires").then().spec(problem(401, "AUTHENTICATION_REQUIRED"));
        api.submit(CHECKER, key(), body).then().spec(problem(403, "ACCESS_DENIED"));
        Response pending = api.submit(DUAL, key(), body);
        pending.then().spec(json(201, "wire")).body("status", equalTo("PENDING_APPROVAL"));
        String id = pending.path("id");
        api.action(MAKER, id, "approve").then().spec(problem(403, "ACCESS_DENIED"));
        api.action(DUAL, id, "approve").then().spec(problem(403, "SELF_APPROVAL"));
        api.action(CHECKER, id, "release").then().spec(problem(409, "INVALID_TRANSITION"));
        api.action(CHECKER, id, "approve").then().spec(json(200, "wire")).body("status", equalTo("APPROVED"));
        balances(debtor, "19999.99", "10000.01");
    }

    @Test(groups = {"api", "regression"})
    public void refusesExpiredAndTamperedTokens() {
        Instant signIn = Instant.parse("2026-07-06T14:00:00Z");
        fixtures.freeze(signIn);
        try {
            var maker = environment.credentials(MAKER);
            String token = api.token(maker.username(), maker.password()).path("accessToken");
            fixtures.freeze(signIn.plusSeconds(900));
            api.bearer(token).get("/api/v1/wires").then().spec(json(200, "wire-page"));

            String[] parts = token.split("\\.");
            String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            assertTrue(claims.contains("\"MAKER\""), "The token carries the role");
            String promoted = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(claims.replace("MAKER", "CHECKER").getBytes(StandardCharsets.UTF_8));
            api.bearer(parts[0] + "." + promoted + "." + parts[2]).get("/api/v1/wires").then().spec(problem(401, "INVALID_TOKEN"))
                    .header("WWW-Authenticate", containsString("invalid_token"));

            fixtures.freeze(signIn.plusSeconds(901));
            api.bearer(token).get("/api/v1/wires").then().spec(problem(401, "INVALID_TOKEN"));
        } finally {
            fixtures.resetClock();
        }
        api.token("maker", "invalid-fixture-password").then().spec(problem(401, "INVALID_CREDENTIALS"));
    }

    /** The other tests sign in with tokens. Basic authentication is deprecated and still has the same rules. */
    @Test(groups = {"api", "regression"})
    public void keepsBasicAuthenticationUntilItIsRemoved() {
        var maker = environment.credentials(MAKER);
        api.anonymous().auth().preemptive().basic(maker.username(), maker.password())
                .get("/api/v1/wires").then().spec(json(200, "wire-page"));
        api.anonymous().auth().preemptive().basic(maker.username(), maker.password())
                .post("/api/v1/wires/{id}/approve", key()).then().spec(problem(403, "ACCESS_DENIED"));
    }

    @DataProvider
    Object[][] cutoffs() {
        return new Object[][]{
                {"2026-07-02T18:59:59Z", "2026-07-02"}, {"2026-07-02T19:00:00Z", "2026-07-03"},
                {"2026-07-04T14:00:00Z", "2026-07-06"}, {"2026-07-01T14:00:00Z", "2026-07-02"},
                {"2026-12-24T20:00:00Z", "2026-12-29"}
        };
    }

    @Test(groups = {"api", "regression"}, dataProvider = "cutoffs")
    public void usesServerClockForCutoffWeekendsAndHolidays(String instant, String date) {
        try {
            fixtures.freeze(Instant.parse(instant));
            fixtures.create(domestic(fixtures.account(), "5.00")).then().body("valueDate", equalTo(date));
        } finally {
            fixtures.resetClock();
        }
    }

    @Test(groups = {"api", "regression"})
    public void flagsAndConfirmsSuspectedDuplicateWithinWindow() {
        String debtor = fixtures.account();
        var request = domestic(debtor, "12.00");
        try {
            Instant baseline = Instant.parse("2026-07-02T14:00:00Z");
            fixtures.freeze(baseline);
            fixtures.create(request);
            fixtures.freeze(baseline.plusSeconds(86400));
            Response duplicate = fixtures.create(request);
            duplicate.then().body("status", equalTo("VALIDATED")).body("flags", contains("DUPLICATE_SUSPECTED"));
            String id = duplicate.path("id");
            api.action(CHECKER, id, "release").then().spec(problem(409, "DUPLICATE_SUSPECTED"));
            api.action(CHECKER, id, "confirm-duplicate").then().spec(problem(403, "ACCESS_DENIED"));
            api.action(MAKER, id, "confirm-duplicate").then().spec(json(200, "wire"))
                    .body("status", equalTo("APPROVED")).body("duplicateConfirmed", equalTo(true));
            fixtures.freeze(baseline.plusSeconds(172801));
            fixtures.create(request).then().body("flags", empty());
            balances(debtor, "29964.00", "36.00");
        } finally {
            fixtures.resetClock();
        }
    }

    @Test(groups = {"api", "regression"})
    public void clearsAndRejectsScreeningHolds() {
        var payment = domestic(fixtures.account(), "11000.00");
        payment.put("creditorName", "Fixture SCREENING Match");
        Response hold = fixtures.create(payment);
        hold.then().body("status", equalTo("ON_HOLD"));
        String id = hold.path("id");
        api.as(MAKER).contentType(ContentType.JSON).body("{\"clear\":true,\"reason\":\"Fixture\"}")
                .post("/api/v1/wires/{id}/compliance-decision", id).then().spec(problem(403, "ACCESS_DENIED"));
        api.decision(id, true).then().spec(json(200, "wire")).body("status", equalTo("PENDING_APPROVAL"));
        api.action(CHECKER, id, "approve").then().spec(json(200, "wire")).body("status", equalTo("APPROVED"));
        var second = domestic(fixtures.account(), "50.00");
        second.put("creditorName", "Fixture Screening Match");
        api.decision(fixtures.create(second).path("id"), false).then().spec(json(200, "wire"))
                .body("status", equalTo("REJECTED"));
    }

    @Test(groups = {"api", "regression"})
    public void rescreensBeforeApproval() {
        String debtor = fixtures.account();
        var payment = domestic(debtor, "11000.00");
        payment.put("creditorName", "Fixture Creditor " + key());
        Response wire = fixtures.create(payment);
        wire.then().body("status", equalTo("PENDING_APPROVAL"));
        String id = wire.path("id");
        fixtures.watch((String) payment.get("creditorName"));
        api.action(CHECKER, id, "approve").then().spec(json(200, "wire"))
                .body("status", equalTo("ON_HOLD")).body("approvedBy", nullValue());
        balances(debtor, "30000.00", "0");
        api.events(id).then().spec(json(200, "events")).body("reason[-1]", equalTo("SANCTIONS_MATCH"));
    }

    @Test(groups = {"api", "regression"})
    public void rescreensBeforeRelease() {
        String debtor = fixtures.account();
        var payment = domestic(debtor, "50.00");
        payment.put("creditorName", "Fixture Creditor " + key());
        Response wire = fixtures.create(payment);
        wire.then().body("status", equalTo("APPROVED"));
        String id = wire.path("id");
        fixtures.watch((String) payment.get("creditorName"));
        api.action(CHECKER, id, "release").then().spec(json(200, "wire")).body("status", equalTo("ON_HOLD"));
        api.pacs008(id).then().spec(problem(409, "PACS008_UNAVAILABLE"));
        balances(debtor, "29950.00", "50.00");
        api.decision(id, false).then().spec(json(200, "wire")).body("status", equalTo("REJECTED"));
        balances(debtor, "30000.00", "0");
    }

    @Test(groups = {"api", "regression"})
    public void checkerRejectsPendingWireWithoutTakingFunds() {
        String debtor = fixtures.account();
        String id = fixtures.create(domestic(debtor, "12000.00")).path("id");
        api.reject(id, "Synthetic rejection").then().spec(json(200, "wire")).body("status", equalTo("REJECTED"));
        api.events(id).then().spec(json(200, "events"))
                .body("reason[-1]", equalTo("CHECKER_REJECTED | Synthetic rejection"));
        balances(debtor, "30000.00", "0");
    }

    @Test(groups = {"api", "regression"})
    public void settlesAndReturnsFullAmountOnlyOnce() {
        String debtor = fixtures.account();
        Response wire = fixtures.create(domestic(debtor, "99.25"));
        String id = wire.path("id");
        api.action(CHECKER, id, "release").then().spec(json(200, "wire"));
        api.iso(CHECKER, "pacs002", status(wire, "ACSC")).then().spec(problem(403, "ACCESS_DENIED"));
        api.iso(COMPLIANCE, "pacs002", status(wire, "ACSC")).then().spec(json(200, "wire")).body("status", equalTo("SETTLED"));
        api.iso(COMPLIANCE, "pacs004", returned(wire, "99.26")).then().spec(problem(409, "RETURN_AMOUNT_MISMATCH"));
        String returned = returned(wire, "99.25");
        api.iso(COMPLIANCE, "pacs004", returned).then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));
        api.iso(COMPLIANCE, "pacs004", returned).then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));
        balances(debtor, "30000.00", "0");
        api.events(id).then().spec(json(200, "events"))
                .body("toStatus.findAll { it == 'RETURNED' }", hasSize(1));
    }

    @Test(groups = {"api", "regression"})
    public void rejectsReleasedPaymentAndValidatesOriginalReference() {
        String debtor = fixtures.account();
        Response wire = fixtures.create(domestic(debtor, "25.00"));
        api.action(CHECKER, wire.path("id"), "release").then().spec(json(200, "wire"));
        api.iso(COMPLIANCE, "pacs002", "<Document/>").then().spec(problem(400, "INVALID_XML"));
        api.iso(COMPLIANCE, "pacs002", status(wire, "RJCT").replace(wire.path("endToEndId"), "fixture-mismatch"))
                .then().spec(problem(409, "ORIGINAL_REFERENCE_MISMATCH"));
        api.iso(COMPLIANCE, "pacs002", status(wire, "RJCT")).then().spec(json(200, "wire")).body("status", equalTo("REJECTED"));
        balances(debtor, "30000.00", "0");
    }

    @Test(groups = {"api", "regression"})
    public void exactlyOneParallelApprovalReservesFunds() throws Exception {
        String debtor = fixtures.account();
        String id = fixtures.create(domestic(debtor, "11000.00")).path("id");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Response> approve = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Approval start timed out.");
                return api.action(CHECKER, id, "approve");
            };
            var first = pool.submit(approve);
            var second = pool.submit(approve);
            assertTrue(ready.await(10, TimeUnit.SECONDS), "Both callers must be ready");
            start.countDown();
            Response a = first.get(20, TimeUnit.SECONDS);
            Response b = second.get(20, TimeUnit.SECONDS);
            Response winner = a.statusCode() == 200 ? a : b;
            Response loser = winner == a ? b : a;
            winner.then().spec(json(200, "wire")).body("status", equalTo("APPROVED"));
            loser.then().statusCode(409).body(matchesJsonSchemaInClasspath("schemas/problem.json"))
                    .body("code", isOneOf("CONCURRENT_MODIFICATION", "INVALID_TRANSITION"));
        } finally {
            start.countDown();
        }
        api.events(id).then().spec(json(200, "events"))
                .body("toStatus.findAll { it == 'APPROVED' }", hasSize(1));
        balances(debtor, "19000.00", "11000.00");
    }

    @Test(groups = {"api", "regression"})
    public void paginatesFilteredWiresAndReportsInvalidParameters() {
        String debtor = fixtures.account("1500000.00", "CAD", "ACTIVE");
        for (int index = 0; index < 21; index++) fixtures.create(domestic(debtor, "11000.00"));
        String path = "/api/v1/wires";
        Response first = api.as(CHECKER).queryParam("status", "PENDING_APPROVAL").queryParam("page", 0).get(path);
        first.then().spec(json(200, "wire-page")).body("hasNext", equalTo(true))
                .body("items", hasSize(20)).body("items.status", everyItem(equalTo("PENDING_APPROVAL")));
        Response next = api.as(CHECKER).queryParam("status", "PENDING_APPROVAL").queryParam("page", 1).get(path);
        next.then().spec(json(200, "wire-page")).body("page", equalTo(1)).body("items", not(empty()));
        var intersection = new HashSet<>(first.jsonPath().getList("items.id", String.class));
        intersection.retainAll(next.jsonPath().getList("items.id", String.class));
        assertTrue(intersection.isEmpty(), "Adjacent pages must not repeat wires");
        api.as(MAKER).queryParam("page", -1).get(path).then().spec(problem(400, "INVALID_PAGE"));
        api.wire("not-a-uuid").then().spec(problem(400, "INVALID_PARAMETER")).body("field", equalTo("id"));
        api.wire(java.util.UUID.randomUUID().toString()).then().spec(problem(404, "WIRE_NOT_FOUND"));
        api.submit(MAKER, null, domestic(debtor, "2.00")).then().spec(problem(400, "INVALID_IDEMPOTENCY_KEY"));
        api.account(java.util.UUID.randomUUID().toString()).then().spec(problem(404, "ACCOUNT_NOT_FOUND"));
        api.as(MAKER).header("Idempotency-Key", key()).contentType(ContentType.JSON).body("{")
                .post(path).then().spec(problem(400, "INVALID_BODY"));
    }

    @Test(groups = {"api", "regression"})
    public void showsReferenceDataAndSettlementFilesToSignedInUsers() {
        for (String path : List.of("/api/v1/reference-data", "/api/v1/settlement-files")) {
            api.anonymous().get(path).then().spec(problem(401, "AUTHENTICATION_REQUIRED"));
            api.as(MAKER).get(path).then().spec(json(200, path.substring(path.lastIndexOf('/') + 1)));
        }
        // Only a hosted demo has the reset user, so nobody can reset this instance.
        for (var role : List.of(MAKER, CHECKER, COMPLIANCE)) {
            api.as(role).post("/api/v1/demo-reset").then().spec(problem(403, "ACCESS_DENIED"));
        }
    }

    private void balances(String id, String available, String reserved) {
        fixtures.assertBalances(id, available, reserved);
    }
}
