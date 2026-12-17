package com.wirecheck.qa;

import com.wirecheck.qa.ApiEnvironment.Role;
import io.cucumber.java.After;
import io.cucumber.java.ParameterType;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.restassured.response.Response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiClient.problem;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.testng.Assert.assertEquals;

/**
 * Cucumber creates a new instance for each scenario, so these fields are never shared.
 * Steps that "try" an action keep its response for the refusal check. All others require success.
 */
public class WireSteps {
    private static final ZoneId HALIFAX = ZoneId.of("America/Halifax");
    private static final Set<String> FORBIDDEN = Set.of("ACCESS_DENIED", "SELF_APPROVAL");

    private final ApiClient api = new ApiClient(ApiEnvironment.load());
    private final Fixtures fixtures = new Fixtures(api);
    private String debtor;
    private Map<String, Object> payment;
    private String key;
    private Response wire;
    private Response attempt;
    private Instant now;

    @ParameterType("\\d+\\.\\d{2}")
    public String amount(String value) {
        return value;
    }

    @ParameterType("the maker|the checker|the dual-role user")
    public Role user(String name) {
        return switch (name) {
            case "the maker" -> MAKER;
            case "the checker" -> CHECKER;
            default -> DUAL;
        };
    }

    @ParameterType("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")
    public Instant halifaxTime(String value) {
        return LocalDateTime.parse(value.replace(' ', 'T')).atZone(HALIFAX).toInstant();
    }

    @ParameterType("awaiting approval|awaiting duplicate confirmation|on hold|approved|rejected|settled|returned")
    public String outcome(String value) {
        return value;
    }

    @After
    public void restoreClock() {
        if (now != null) fixtures.resetClock();
    }

    @Given("a CAD account with {amount} available")
    public void activeAccount(String balance) {
        debtor = fixtures.account(balance, "CAD", "ACTIVE");
    }

    @Given("a frozen CAD account with {amount} available")
    public void frozenAccount(String balance) {
        debtor = fixtures.account(balance, "CAD", "FROZEN");
    }

    @Given("the time in Halifax is {halifaxTime}")
    public void setTime(Instant instant) {
        now = instant;
        fixtures.freeze(now);
    }

    @When("{int} hours and {int} seconds pass")
    public void advanceTime(int hours, int seconds) {
        setTime(now.plusSeconds(hours * 3600L + seconds));
    }

    @When("{user} submits/submitted a wire for {amount} CAD")
    public void submit(Role user, String amount) {
        send(user, domestic(debtor, amount));
        created();
    }

    @When("the maker submits/submitted a wire for {amount} CAD to {string}")
    public void submitTo(String amount, String creditor) {
        var body = domestic(debtor, amount);
        body.put("creditorName", creditor);
        send(MAKER, body);
        created();
    }

    /** A one-off name keeps a later watchlist entry from holding any other scenario's wire. */
    @Given("the maker submitted a wire for {amount} CAD to a new creditor")
    public void submitToNewCreditor(String amount) {
        submitTo(amount, "Fixture Creditor " + key());
    }

    @Given("the watchlist is updated to include the creditor name")
    public void watchCreditor() {
        fixtures.watch((String) payment.get("creditorName"));
    }

    @When("the maker tries to submit a wire for {amount} CAD")
    public void trySubmit(String amount) {
        send(MAKER, domestic(debtor, amount));
    }

    @Given("another wire for {amount} CAD has reserved funds")
    public void reserveElsewhere(String amount) {
        fixtures.create(domestic(debtor, amount)).then().body("status", equalTo("APPROVED"));
    }

    @When("the maker resends the same request")
    public void resend() {
        attempt = api.submit(MAKER, key, payment);
    }

    @When("the maker tries to reuse the request key for {amount} CAD")
    public void reuseKey(String amount) {
        payment.put("amount", new BigDecimal(amount));
        attempt = api.submit(MAKER, key, payment);
    }

    @When("the maker submits the same payment as a new request")
    public void submitAgain() {
        send(MAKER, payment);
        created();
    }

    @When("the maker confirms the duplicate")
    public void confirmDuplicate() {
        succeeds(api.action(MAKER, id(), "confirm-duplicate"));
    }

    @When("the checker approves the wire")
    public void approve() {
        succeeds(api.action(CHECKER, id(), "approve"));
    }

    @When("the checker releases/released the wire")
    public void release() {
        succeeds(api.action(CHECKER, id(), "release"));
    }

    @When("the checker rejects the wire")
    public void reject() {
        succeeds(api.reject(id(), "Synthetic rejection"));
    }

    @When("{user} tries to approve the wire")
    public void tryApprove(Role user) {
        attempt = api.action(user, id(), "approve");
    }

    @When("{user} tries to release the wire")
    public void tryRelease(Role user) {
        attempt = api.action(user, id(), "release");
    }

    @When("the compliance officer clears the hold")
    public void clearHold() {
        succeeds(api.decision(id(), true));
    }

    @When("the compliance officer rejects the hold")
    public void rejectHold() {
        succeeds(api.decision(id(), false));
    }

    @When("the compliance officer files/filed a settlement report")
    public void settle() {
        succeeds(api.iso(COMPLIANCE, "pacs002", status(wire, "ACSC")));
    }

    @When("the compliance officer files/filed a rejection report")
    public void rejectReleased() {
        succeeds(api.iso(COMPLIANCE, "pacs002", status(wire, "RJCT")));
    }

    @When("the compliance officer files/filed a return for {amount} CAD")
    public void returnFunds(String amount) {
        succeeds(api.iso(COMPLIANCE, "pacs004", returned(wire, amount)));
    }

    @When("the compliance officer tries to file a return for {amount} CAD")
    public void tryReturn(String amount) {
        attempt = api.iso(COMPLIANCE, "pacs004", returned(wire, amount));
    }

    @Then("the attempt is refused with {word}")
    public void refused(String code) {
        attempt.then().spec(problem(FORBIDDEN.contains(code) ? 403 : 409, code));
    }

    @Then("the original wire is returned")
    public void sameWire() {
        attempt.then().spec(json(200, "wire")).body("id", equalTo(id()));
    }

    @Then("the wire is {outcome}")
    public void wireIs(String outcome) {
        var current = api.wire(id()).then().spec(json(200, "wire"));
        switch (outcome) {
            case "awaiting approval" -> current.body("status", equalTo("PENDING_APPROVAL"));
            case "awaiting duplicate confirmation" -> current.body("status", equalTo("VALIDATED"))
                    .body("flags", contains("DUPLICATE_SUSPECTED")).body("duplicateConfirmed", equalTo(false));
            case "on hold" -> current.body("status", equalTo("ON_HOLD"));
            default -> current.body("status", equalTo(outcome.toUpperCase(Locale.ROOT)));
        }
    }

    @Then("the account has {amount} available and {amount} reserved")
    public void accountHas(String available, String reserved) {
        fixtures.assertBalances(debtor, available, reserved);
    }

    @Then("the value date is {word}")
    public void valueDate(String date) {
        api.wire(id()).then().spec(json(200, "wire")).body("valueDate", equalTo(date));
    }

    @Then("the wire history is {string}")
    public void history(String states) {
        List<String> actual = api.events(id()).then().spec(json(200, "events")).extract().path("toStatus");
        assertEquals(actual, List.of(states.split(", ")));
    }

    private void send(Role user, Map<String, Object> body) {
        payment = body;
        key = key();
        attempt = api.submit(user, key, body);
    }

    private void created() {
        attempt.then().spec(json(201, "wire"));
        wire = attempt;
    }

    private static void succeeds(Response response) {
        response.then().spec(json(200, "wire"));
    }

    private String id() {
        return wire.path("id");
    }
}
