package com.wirecheck.qa;

import com.wirecheck.qa.utils.SettlementFile;
import io.restassured.http.ContentType;
import io.restassured.mapper.ObjectMapperType;
import io.restassured.response.Response;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.wirecheck.qa.ApiEnvironment.Role.MAKER;
import static com.wirecheck.qa.ApiClient.json;
import static org.hamcrest.Matchers.equalTo;
import static org.testng.Assert.assertEquals;

final class Fixtures {
    private final ApiClient api;

    Fixtures(ApiClient api) {
        this.api = api;
    }

    String account(String balance, String currency, String status) {
        return api.fixture().contentType(ContentType.JSON)
                .body(Map.of("balance", new BigDecimal(balance), "currency", currency, "status", status),
                        ObjectMapperType.JACKSON_2)
                .post("/qa-fixtures/accounts").then().statusCode(201).extract().path("id");
    }

    String account() {
        return account("30000.00", "CAD", "ACTIVE");
    }

    Response create(Map<String, Object> payment) {
        Response response = api.submit(MAKER, key(), payment);
        response.then().spec(json(201, "wire"));
        return response;
    }

    void freeze(Instant instant) {
        api.fixture().contentType(ContentType.JSON)
                .body(Map.of("instant", instant.toString()), ObjectMapperType.JACKSON_2)
                .put("/qa-fixtures/clock").then().statusCode(204);
        api.forgetTokens();
    }

    void resetClock() {
        api.fixture().delete("/qa-fixtures/clock").then().statusCode(204);
        api.forgetTokens();
    }

    void watch(String name) {
        api.fixture().contentType(ContentType.JSON)
                .body(Map.of("name", name), ObjectMapperType.JACKSON_2)
                .post("/qa-fixtures/watchlist").then().statusCode(204);
    }

    Response requestSettlementFile(String businessDate) {
        return api.fixture().post("/qa-fixtures/settlement-files/{date}", businessDate);
    }

    SettlementFile settlementFile(String businessDate) {
        Response response = requestSettlementFile(businessDate);
        response.then().statusCode(200);
        return SettlementFile.parse(response.asByteArray());
    }

    void assertBalances(String id, String available, String reserved) {
        Response response = api.account(id);
        response.then().spec(json(200, "account")).body("id", equalTo(id));
        assertEquals(new BigDecimal(response.jsonPath().getString("availableBalance")).compareTo(new BigDecimal(available)), 0,
                "Available balance is " + response.jsonPath().getString("availableBalance") + ", expected " + available);
        assertEquals(new BigDecimal(response.jsonPath().getString("reservedBalance")).compareTo(new BigDecimal(reserved)), 0,
                "Reserved balance is " + response.jsonPath().getString("reservedBalance") + ", expected " + reserved);
    }

    static String key() {
        return UUID.randomUUID().toString();
    }

    static String creditorAccount() {
        return new BigInteger(key().replace("-", ""), 16).toString().substring(0, 16);
    }

    static Map<String, Object> domestic(String debtor, String amount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("debtorAccountId", debtor);
        body.put("amount", new BigDecimal(amount));
        body.put("currency", "CAD");
        body.put("creditorName", "Fixture HTTP Creditor");
        body.put("creditorInstitution", "000");
        body.put("creditorTransit", "00002");
        body.put("creditorAccount", creditorAccount());
        body.put("purpose", "Synthetic API transfer");
        return body;
    }

    static Map<String, Object> international(String debtor) {
        var body = domestic(debtor, "25.00");
        body.remove("creditorInstitution");
        body.remove("creditorTransit");
        body.remove("creditorAccount");
        body.put("currency", "USD");
        body.put("creditorBic", "MHBXZZ00XXX");
        body.put("creditorIban", "GB56ZZZZ00000000000000");
        return body;
    }

    static String status(Response wire, String state) {
        return "<Document xmlns=\"urn:wirecheck:teaching:pacs.002\"><FIToFIPmtStsRpt>"
                + references(wire) + "<TxSts>" + state + "</TxSts></FIToFIPmtStsRpt></Document>";
    }

    static String returned(Response wire, String amount) {
        return returned(wire, amount, "FIXTURE");
    }

    static String returned(Response wire, String amount, String reasonCode) {
        return "<Document xmlns=\"urn:wirecheck:teaching:pacs.004\"><PmtRtr>" + references(wire)
                + "<RtrdIntrBkSttlmAmt Ccy=\"" + wire.path("currency") + "\">" + amount
                + "</RtrdIntrBkSttlmAmt><ReturnReason>" + reasonCode + "</ReturnReason></PmtRtr></Document>";
    }

    private static String references(Response wire) {
        return "<OrgnlMsgId>" + wire.path("messageId") + "</OrgnlMsgId><OrgnlEndToEndId>"
                + wire.path("endToEndId") + "</OrgnlEndToEndId>";
    }
}
