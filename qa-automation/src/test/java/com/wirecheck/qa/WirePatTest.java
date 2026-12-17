package com.wirecheck.qa;

import com.wirecheck.qa.ApiEnvironment.Role;
import io.restassured.response.Response;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiClient.problem;
import static com.wirecheck.qa.ApiEnvironment.Role.*;
import static com.wirecheck.qa.Fixtures.*;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.*;
import static org.testng.Assert.*;

/**
 * Post-application checks for a deployed release. A missing prerequisite skips the check, which the
 * release record reports as blocked. Only the last check writes, and only with pat.write=true.
 */
public class WirePatTest {
    private ApiEnvironment environment;
    private ApiClient api;

    @BeforeClass(alwaysRun = true)
    public void configure() {
        environment = ApiEnvironment.load();
        api = new ApiClient(environment);
    }

    @Test(groups = "pat")
    public void runsTheExpectedRevision() {
        api.anonymous().get("/actuator/health").then().statusCode(200).body(matchesJsonSchemaInClasspath("schemas/health.json"));
        String expected = System.getProperty("pat.revision", "");
        if (expected.isBlank()) throw new SkipException("Blocked: set pat.revision to the released commit.");
        api.anonymous().get("/actuator/info").then().statusCode(200).body("app.revision", equalTo(expected));
    }

    @DataProvider
    Object[][] roles() {
        return new Object[][]{{MAKER}, {CHECKER}, {COMPLIANCE}};
    }

    @Test(groups = "pat", dataProvider = "roles")
    public void letsEachRoleRead(Role role) {
        api.as(role).get("/api/v1/wires").then().spec(json(200, "wire-page"));
        api.as(role).get("/api/v1/accounts/{id}", WireE2eTest.CAD_ACCOUNT).then().spec(json(200, "account"));
    }

    @Test(groups = "pat")
    public void refusesAnonymousAndWrongRoleRequests() {
        api.anonymous().get("/api/v1/wires").then().spec(problem(401, "AUTHENTICATION_REQUIRED"));
        api.action(MAKER, java.util.UUID.randomUUID().toString(), "approve").then().spec(problem(403, "ACCESS_DENIED"));
    }

    @Test(groups = "pat")
    public void servesTheOperatorPagesWithoutQaRoutes() {
        try (Browser browser = new Browser(environment.origin())) {
            var list = new LoginPage(browser).open().signIn(environment.credentials(CHECKER));
            assertEquals(list.heading(), "Wires");
            assertEquals(list.openQueue("approval-queue-link").heading(), "Approval queue");
            browser.open("/qa-fixtures/accounts");
            assertTrue(browser.bodyText().contains("\"status\":404"), "QA fixture routes must not be deployed");
        }
    }

    @Test(groups = "pat")
    public void completesAndReversesOneSmallWire() {
        if (!Boolean.getBoolean("pat.write")) throw new SkipException("Blocked: pat.write=true is required to create a wire.");
        Response before = api.account(WireE2eTest.CAD_ACCOUNT);
        Response wire = new Fixtures(api).create(domestic(WireE2eTest.CAD_ACCOUNT, "1.00"));
        String id = wire.path("id");
        api.action(CHECKER, id, "release").then().spec(json(200, "wire")).body("status", equalTo("RELEASED"));
        api.pacs008(id).then().statusCode(200).body(containsString(wire.<String>path("messageId")));
        api.iso(COMPLIANCE, "pacs002", status(wire, "ACSC")).then().spec(json(200, "wire")).body("status", equalTo("SETTLED"));
        api.iso(COMPLIANCE, "pacs004", returned(wire, "1.00")).then().spec(json(200, "wire")).body("status", equalTo("RETURNED"));
        api.events(id).then().spec(json(200, "events")).body("toStatus", hasSize(6));
        assertEquals(api.account(WireE2eTest.CAD_ACCOUNT).asString(), before.asString(), "The check must leave the balance unchanged");
    }
}
