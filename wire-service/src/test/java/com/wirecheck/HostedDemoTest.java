package com.wirecheck;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Runs the service as a hosted demo, with a read-only PAT user and a reset user. */
@SpringBootTest(properties = "wirecheck.settlement.cron=-")
@AutoConfigureMockMvc
@Testcontainers
class HostedDemoTest {
    private static final String PASSWORD = "Synthetic-machine-password";
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16.16");
    @TempDir
    static Path settlementFiles;

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("wirecheck.settlement.directory", settlementFiles::toString);
        String hash = new BCryptPasswordEncoder().encode(PASSWORD);
        properties.add("wirecheck.pat.password-hash", () -> hash);
        properties.add("wirecheck.reset.password-hash", () -> hash);
    }

    @Autowired MockMvc http;
    @Autowired JdbcTemplate jdbc;
    @Autowired JdbcClient client;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping routes;

    @Test
    void resetRestoresTheExactSeedAndKeepsTheAuditProtection() throws Exception {
        Map<String, String> seed = database();
        assertThat(seed).containsOnlyKeys("accounts", "business_holidays", "demo_users", "sanctions_watchlist", "wire_events", "wires");
        submitWire("reset-1");
        jdbc.update("UPDATE accounts SET status = 'FROZEN' WHERE holder_name = 'MHB Fixture USD'");
        jdbc.update("UPDATE demo_users SET password_hash = 'changed' WHERE username IN ('maker', 'pat')");
        jdbc.update("INSERT INTO sanctions_watchlist VALUES ('visitor entry')");
        jdbc.update("DELETE FROM business_holidays WHERE holiday_date = '2026-07-01'");
        Files.writeString(settlementFiles.resolve("WIRESETL.D20260702.dat"), "old");
        Files.writeString(settlementFiles.resolve("notes.txt"), "kept");
        Map<String, String> changed = database();
        seed.forEach((table, rows) -> assertThat(changed.get(table)).as(table).isNotEqualTo(rows));

        http.perform(post("/api/v1/demo-reset").with(httpBasic("demo-reset", PASSWORD))).andExpect(status().isNoContent());

        assertThat(database()).isEqualTo(seed);
        try (var files = Files.list(settlementFiles)) {
            assertThat(files.map(file -> file.getFileName().toString())).containsExactly("notes.txt");
        }
        submitWire("reset-1");
        assertThat(jdbc.queryForObject("SELECT min(id) FROM wire_events", Integer.class)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM wire_events")).hasStackTraceContaining("wire_events is append-only");
        http.perform(post("/api/v1/demo-reset").with(httpBasic("demo-reset", PASSWORD))).andExpect(status().isNoContent());
    }

    @Test
    void viewerReadsButEveryWritingRouteRefusesIt() throws Exception {
        for (String path : List.of("/api/v1/wires", "/api/v1/reference-data", "/api/v1/settlement-files")) {
            http.perform(get(path).with(httpBasic("pat", PASSWORD))).andExpect(status().isOk());
        }
        Map<String, String> before = database();
        int checked = 0;
        for (var route : routes.getHandlerMethods().keySet()) {
            for (var method : route.getMethodsCondition().getMethods()) {
                for (String pattern : route.getPatternValues()) {
                    if (method.name().equals("GET") || pattern.equals("/api/auth/token")) continue;
                    String path = pattern.replaceAll("\\{action:([^|}]+)[^}]*}", "$1").replaceAll("\\{id}", "00000000-0000-4000-8000-000000000101");
                    var call = request(HttpMethod.valueOf(method.name()), path).contentType(MediaType.APPLICATION_JSON).content("{}");
                    http.perform(path.startsWith("/api/") ? call.with(httpBasic("pat", PASSWORD)) : call.with(user("pat").roles("VIEWER")).with(csrf()))
                            .andExpect(result -> assertThat(result.getResponse().getStatus()).as(method + " " + path).isEqualTo(403));
                    checked++;
                }
            }
        }
        assertThat(checked).as("writing routes").isGreaterThanOrEqualTo(11);
        assertThat(database()).isEqualTo(before);
    }

    @Test
    void onlyTheResetUserCanReset() throws Exception {
        for (String name : List.of("maker", "checker", "compliance")) {
            http.perform(post("/api/v1/demo-reset").with(httpBasic(name, "WireCheck-Demo-Only!"))).andExpect(status().isForbidden());
        }
        http.perform(post("/api/v1/demo-reset")).andExpect(status().isUnauthorized());
    }

    @Test
    void showsTheAppliedVersionReferenceDataAndSettlementFiles() throws Exception {
        http.perform(get("/api/v1/reference-data").with(httpBasic("pat", PASSWORD))).andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("3")).andExpect(jsonPath("$.accounts", hasSize(4)))
                .andExpect(jsonPath("$.accounts[0].availableBalance").doesNotExist())
                .andExpect(jsonPath("$.holidays", hasSize(23))).andExpect(jsonPath("$.watchlistEntries").value(1));
        for (String day : List.of("20260702", "20260706", "20260703")) {
            Files.writeString(settlementFiles.resolve("WIRESETL.D" + day + ".dat"), "synthetic");
        }
        Files.writeString(settlementFiles.resolve("WIRESETL.D20260707.dat.partial"), "unfinished");
        http.perform(get("/api/v1/settlement-files").with(httpBasic("pat", PASSWORD))).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3))).andExpect(jsonPath("$[0].name").value("WIRESETL.D20260706.dat"))
                .andExpect(jsonPath("$[0].businessDate").value("2026-07-06")).andExpect(jsonPath("$[0].bytes").value(9));
        try (var files = Files.list(settlementFiles)) {
            for (Path file : files.toList()) Files.delete(file);
        }
    }

    @Test
    void removesMachineUsersWithoutAHashAndRefusesAPlainPassword() {
        new MachineUsers(client, "", "").apply();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_users WHERE role IN ('VIEWER', 'OPERATOR')", Integer.class)).isZero();
        assertThatThrownBy(() -> new MachineUsers(client, PASSWORD, "").apply())
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(PASSWORD);
        String hash = new BCryptPasswordEncoder().encode(PASSWORD);
        new MachineUsers(client, hash, hash).apply();
        assertThat(jdbc.queryForList("SELECT username FROM demo_users WHERE role IN ('VIEWER', 'OPERATOR')", String.class))
                .containsExactlyInAnyOrder("pat", "demo-reset");
    }

    private void submitWire(String key) throws Exception {
        http.perform(post("/api/v1/wires").with(httpBasic("maker", "WireCheck-Demo-Only!")).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"debtorAccountId":"00000000-0000-4000-8000-000000000101","amount":10.00,"currency":"CAD",
                         "creditorName":"Fixture visitor","creditorInstitution":"000","creditorTransit":"00002",
                         "creditorAccount":"77","purpose":"Synthetic visit"}""")).andExpect(status().isCreated());
    }

    /** Reads every table, so a table that a later migration adds cannot be left out of the reset. */
    private Map<String, String> database() {
        var content = new TreeMap<String, String>();
        for (String table : jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' "
                + "AND table_name <> 'flyway_schema_history'", String.class)) {
            content.put(table, String.join("\n", jdbc.queryForList("SELECT t::text FROM " + table + " t ORDER BY 1", String.class)));
        }
        return content;
    }
}
