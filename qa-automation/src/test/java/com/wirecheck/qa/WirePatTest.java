package com.wirecheck.qa;

import io.restassured.filter.Filter;
import io.restassured.response.Response;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static com.wirecheck.qa.ApiClient.json;
import static com.wirecheck.qa.ApiClient.problem;
import static com.wirecheck.qa.ApiEnvironment.Role.PAT;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.*;
import static org.testng.Assert.*;

/**
 * Read-only checks for a deployed release. The PAT user has the VIEWER role, and its password exists only in the
 * pipeline. The guard below stops a check that tries to send anything other than a read or a sign-in.
 */
public class WirePatTest {
    private static final Filter READ_ONLY = (request, response, context) -> {
        boolean signIn = "POST".equals(request.getMethod()) && request.getURI().endsWith("/api/auth/token");
        assertTrue("GET".equals(request.getMethod()) || signIn, "PAT must not send " + request.getMethod() + " " + request.getURI());
        return context.next(request, response);
    };
    private ApiEnvironment environment;
    private ApiClient api;

    @BeforeClass(alwaysRun = true)
    public void configure() {
        environment = ApiEnvironment.load();
        api = new ApiClient(environment, READ_ONLY);
    }

    @Test(groups = "pat")
    public void isHealthy() {
        api.anonymous().get("/actuator/health").then().statusCode(200).body(matchesJsonSchemaInClasspath("schemas/health.json"));
    }

    @Test(groups = "pat")
    public void runsTheDeployedRevision() {
        api.anonymous().get("/actuator/info").then().statusCode(200).body("app.revision", equalTo(setting("pat.revision")));
    }

    /** After a rollback the database can be ahead of the app, because migrations are never undone. */
    @Test(groups = "pat")
    public void hasEveryMigrationOfTheRevision() {
        int expected = Integer.parseInt(setting("pat.schema"));
        int applied = Integer.parseInt(api.as(PAT).get("/api/v1/reference-data").then().spec(json(200, "reference-data"))
                .extract().path("schemaVersion"));
        assertTrue(applied >= expected, "Flyway version is " + applied + ", but this release needs at least " + expected);
    }

    @Test(groups = "pat")
    public void servesTheOpenApiDocument() {
        Response document = api.anonymous().get("/v3/api-docs");
        document.then().statusCode(200).body("openapi", startsWith("3."));
        assertTrue(document.jsonPath().getMap("paths").keySet().containsAll(
                java.util.List.of("/api/auth/token", "/api/v1/wires", "/api/v1/settlement-files")));
        api.anonymous().get("/swagger-ui/index.html").then().statusCode(200);
    }

    /** Balances are left out, because visitors can change them. */
    @Test(groups = "pat")
    public void holdsTheSeededReferenceData() {
        api.as(PAT).get("/api/v1/reference-data").then().spec(json(200, "reference-data"))
                .body("accounts.holderName", hasItems("MHB Fixture CAD", "MHB Fixture USD", "MHB Fixture Frozen", "MHB Fixture Low Balance"))
                .body("accounts.find { it.holderName == 'MHB Fixture Frozen' }.status", equalTo("FROZEN"))
                .body("holidays", hasItems("2026-12-28", "2027-01-01"))
                .body("watchlistEntries", greaterThanOrEqualTo(1));
        api.as(PAT).get("/api/v1/accounts/{id}", WireE2eTest.CAD_ACCOUNT).then().spec(json(200, "account"))
                .body("currency", equalTo("CAD"));
    }

    @Test(groups = "pat")
    public void listsSettlementFiles() {
        api.as(PAT).get("/api/v1/settlement-files").then().spec(json(200, "settlement-files"));
    }

    @Test(groups = "pat")
    public void issuesAReadOnlyToken() {
        var pat = environment.credentials(PAT);
        Response issued = api.token(pat.username(), pat.password());
        issued.then().spec(json(200, "token"));
        String claims = new String(Base64.getUrlDecoder().decode(issued.<String>path("accessToken").split("\\.")[1]), StandardCharsets.UTF_8);
        assertEquals(io.restassured.path.json.JsonPath.from(claims).getList("roles"), java.util.List.of("VIEWER"), "Roles of the PAT user");
        api.bearer(issued.path("accessToken")).get("/api/v1/wires").then().spec(json(200, "wire-page"));
    }

    @Test(groups = "pat")
    public void rejectsBadSignInsAndTokens() {
        var pat = environment.credentials(PAT);
        api.token(pat.username(), pat.password() + "x").then().spec(problem(401, "INVALID_CREDENTIALS"));
        api.anonymous().get("/api/v1/wires").then().spec(problem(401, "AUTHENTICATION_REQUIRED"));
        String token = api.token(pat.username(), pat.password()).path("accessToken");
        String unsigned = token.substring(0, token.lastIndexOf('.') + 1) + "A".repeat(43);
        api.bearer(unsigned).get("/api/v1/wires").then().spec(problem(401, "INVALID_TOKEN"));
    }

    private static String setting(String name) {
        String value = System.getProperty(name, "");
        assertFalse(value.isBlank(), "Set " + name + " for this release");
        return value;
    }
}
