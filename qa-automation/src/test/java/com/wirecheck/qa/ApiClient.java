package com.wirecheck.qa;

import io.restassured.builder.RequestSpecBuilder;
import io.restassured.builder.ResponseSpecBuilder;
import io.restassured.config.RestAssuredConfig;
import io.restassured.filter.Filter;
import io.restassured.filter.log.LogDetail;
import io.restassured.http.ContentType;
import io.restassured.mapper.ObjectMapperType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import io.restassured.specification.ResponseSpecification;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static io.restassured.RestAssured.given;
import static io.restassured.config.JsonConfig.jsonConfig;
import static io.restassured.config.LogConfig.logConfig;
import static io.restassured.config.RedirectConfig.redirectConfig;
import static io.restassured.common.config.NumberReturnType.BIG_DECIMAL;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

final class ApiClient {
    private final ApiEnvironment environment;
    private final RequestSpecification common;
    private final Map<ApiEnvironment.Role, Token> tokens = new ConcurrentHashMap<>();

    ApiClient(ApiEnvironment environment, Filter... filters) {
        this.environment = environment;
        var config = RestAssuredConfig.config()
                .jsonConfig(jsonConfig().numberReturnType(BIG_DECIMAL))
                .redirect(redirectConfig().followRedirects(false))
                .logConfig(logConfig().blacklistHeader("Authorization", "X-WireCheck-QA-Key",
                        "Cookie", "Set-Cookie", "Idempotency-Key")
                        .enableLoggingOfRequestAndResponseIfValidationFails(LogDetail.HEADERS));
        common = new RequestSpecBuilder().setBaseUri(environment.origin()).setConfig(config).addFilters(List.of(filters)).build();
    }

    RequestSpecification anonymous() {
        return given().spec(common);
    }

    /** Signs in once for each role and reuses the token until shortly before it expires. */
    RequestSpecification as(ApiEnvironment.Role role) {
        Token token = tokens.get(role);
        if (token == null || System.nanoTime() - token.renewAt() >= 0) {
            var auth = environment.credentials(role);
            Response response = token(auth.username(), auth.password());
            response.then().spec(json(200, "token"));
            token = new Token(response.path("accessToken"),
                    System.nanoTime() + Duration.ofSeconds(response.<Integer>path("expiresIn") - 60L).toNanos());
            tokens.put(role, token);
        }
        return bearer(token.value());
    }

    RequestSpecification bearer(String token) {
        return anonymous().header("Authorization", "Bearer " + token);
    }

    Response token(String username, String password) {
        return anonymous().contentType(ContentType.JSON)
                .body(Map.of("username", username, "password", password), ObjectMapperType.JACKSON_2).post("/api/auth/token");
    }

    /** The service checks expiry against its own clock, so tokens must be renewed when a test moves it. */
    void forgetTokens() {
        tokens.clear();
    }

    RequestSpecification fixture() {
        if (environment.fixtureKey() == null) {
            throw new IllegalStateException("WIRECHECK_QA_KEY is required. Fixtures need an instance that runs the QA bootstrap.");
        }
        return anonymous().header("X-WireCheck-QA-Key", environment.fixtureKey());
    }

    Response submit(ApiEnvironment.Role role, String key, Map<String, Object> body) {
        var request = as(role).contentType(ContentType.JSON);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return request.body(body, ObjectMapperType.JACKSON_2).post("/api/v1/wires");
    }

    Response action(ApiEnvironment.Role role, String id, String operation) {
        return as(role).post("/api/v1/wires/{id}/{operation}", id, operation);
    }

    Response reject(String id, String reason) {
        return as(ApiEnvironment.Role.CHECKER).contentType(ContentType.JSON)
                .body(Map.of("reason", reason), ObjectMapperType.JACKSON_2)
                .post("/api/v1/wires/{id}/reject", id);
    }

    Response decision(String id, boolean clear) {
        return as(ApiEnvironment.Role.COMPLIANCE).contentType(ContentType.JSON)
                .body(Map.of("clear", clear, "reason", "Synthetic API review"), ObjectMapperType.JACKSON_2)
                .post("/api/v1/wires/{id}/compliance-decision", id);
    }

    Response iso(ApiEnvironment.Role role, String type, String xml) {
        return as(role).contentType("application/xml").body(xml).post("/api/v1/iso/{type}", type);
    }

    Response wire(String id) {
        return as(ApiEnvironment.Role.MAKER).get("/api/v1/wires/{id}", id);
    }

    Response events(String id) {
        return as(ApiEnvironment.Role.CHECKER).get("/api/v1/wires/{id}/events", id);
    }

    Response account(String id) {
        return as(ApiEnvironment.Role.MAKER).get("/api/v1/accounts/{id}", id);
    }

    Response pacs008(String id) {
        return as(ApiEnvironment.Role.CHECKER).get("/api/v1/wires/{id}/pacs008", id);
    }

    static ResponseSpecification json(int status, String schema) {
        return new ResponseSpecBuilder().expectStatusCode(status).expectContentType(ContentType.JSON)
                .expectBody(matchesJsonSchemaInClasspath("schemas/" + schema + ".json")).build();
    }

    private record Token(String value, long renewAt) {}

    static ResponseSpecification problem(int status, String code) {
        return new ResponseSpecBuilder().expectStatusCode(status)
                .expectHeader("Content-Type", startsWith("application/problem+json"))
                .expectBody(matchesJsonSchemaInClasspath("schemas/problem.json"))
                .expectBody("status", equalTo(status)).expectBody("code", equalTo(code)).build();
    }
}
