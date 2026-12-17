package com.wirecheck;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static com.wirecheck.DomainRulesTest.problem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "wirecheck.settlement.cron=-")
@AutoConfigureMockMvc
@Testcontainers
class WireServicePostgresTest {
    private static final String PASSWORD = "WireCheck-Demo-Only!";
    private static final String WIRES = "/api/v1/wires";
    private static final Instant BASE_TIME = Instant.parse("2026-07-02T18:59:59Z");
    private static final AtomicInteger ACCOUNT_NUMBER = new AtomicInteger(900000);
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16.16");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired WireService service;
    @Autowired WireStore store;
    @Autowired BusinessCalendar calendar;
    @Autowired MutableClock clock;

    @BeforeEach
    void setTime() {
        clock.set(BASE_TIME);
    }

    @Test
    void appliesMigrationsSeedsCredentialsAndProtectsAuditRows() throws Exception {
        assertThat(jdbc.queryForObject("SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1", String.class))
                .isEqualTo("3");
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(160000, 169999);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_users WHERE password_hash LIKE '$2%'", Integer.class)).isEqualTo(3);
        assertThat(store.isHoliday(java.time.LocalDate.parse("2027-12-28"))).isTrue();
        http.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        http.perform(get("/actuator/info")).andExpect(status().isOk()).andExpect(content().json("{\"app\":{\"revision\":\"unknown\"}}", JsonCompareMode.STRICT));
        http.perform(formLogin("/login").user("maker").password(PASSWORD)).andExpect(redirectedUrl("/wires"));
        WireView wire = created(payment(account("100.00"), "1.00", "Fixture recipient", "0002"));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM wire_events WHERE wire_id = ?", wire.id()))
                .hasStackTraceContaining("wire_events is append-only");
    }

    @Test
    void runsThroughSettlementAndReturnWithAnExactlyOnceCredit() throws Exception {
        UUID account = account("30000.00");
        WireView wire = created(payment(account, "10000.00", "Fixture <creditor>", "0003"));
        assertThat(wire.status()).isEqualTo(WireStatus.APPROVED);
        assertThat(wire.valueDate().toString()).isEqualTo("2026-07-02");
        balances(account, "20000.00", "10000.00");
        http.perform(get(WIRES + "/" + wire.id() + "/pacs008").with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PACS008_UNAVAILABLE"));
        action(wire.id(), "release", "checker").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RELEASED"));
        balances(account, "20000.00", "0.00");
        http.perform(get(WIRES + "/" + wire.id() + "/pacs008").with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andExpect(content().string(containsString("Fixture &lt;creditor&gt;")));
        inbound("pacs002", WireXmlTest.statusMessage(wire.messageId(), wire.endToEndId(), "ACSC"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SETTLED"));
        inbound("pacs004", WireXmlTest.returnMessage(wire.messageId(), wire.endToEndId(), "10000.01", "CAD"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RETURN_AMOUNT_MISMATCH"));
        String returned = WireXmlTest.returnMessage(wire.messageId(), wire.endToEndId(), "10000.00", "CAD");
        inbound("pacs004", returned).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RETURNED"));
        inbound("pacs004", returned).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RETURNED"));
        balances(account, "30000.00", "0.00");
        http.perform(get(WIRES + "/" + wire.id() + "/events").with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$[5].toStatus").value("RETURNED"));
        http.perform(get("/api/v1/accounts/" + account).with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.availableBalance").value(30000));
    }

    @Test
    void separatesCheckerApprovalAndRejectsAStaleVersion() throws Exception {
        UUID account = account("30000.00");
        WireView pending = created(payment(account, "10000.01", "Fixture Approval", "0004"));
        assertThat(pending.status()).isEqualTo(WireStatus.PENDING_APPROVAL);
        balances(account, "30000.00", "0.00");
        Wire stale = service.get(pending.id());
        action(pending.id(), "approve", "maker").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        problem("SELF_APPROVAL", () -> service.approve(pending.id(), "maker"));
        action(pending.id(), "release", "checker").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        action(pending.id(), "approve", "checker").andExpect(status().isOk()).andExpect(jsonPath("$.approvedBy").value("checker"));
        problem("CONCURRENT_MODIFICATION", () -> store.updateState(stale, WireStatus.APPROVED, null, "checker", false, null, BASE_TIME));
        balances(account, "19999.99", "10000.01");
    }

    @Test
    void concurrentCheckersCanReserveOnlyOnce() throws Exception {
        UUID account = account("30000.00");
        WireView pending = created(payment(account, "11000.00", "Fixture Race", "0005"));
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> approveAfter(start, pending.id()));
            var second = threads.submit(() -> approveAfter(start, pending.id()));
            start.countDown();
            assertThat(new int[]{first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
        }
        balances(account, "19000.00", "11000.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM wire_events WHERE wire_id=? AND to_status='APPROVED'",
                Integer.class, pending.id())).isEqualTo(1);
    }

    @Test
    void approvalRollsBackWhenLaterActivityConsumesAvailableFunds() throws Exception {
        UUID account = account("11000.00");
        WireView pending = created(payment(account, "10000.01", "Fixture Unfunded Approval", "0006"));
        created(payment(account, "1500.00", "Fixture First Reserve", "0007"));
        action(pending.id(), "approve", "checker").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        Wire unchanged = service.get(pending.id());
        assertThat(unchanged.status()).isEqualTo(WireStatus.PENDING_APPROVAL);
        assertThat(unchanged.version()).isEqualTo(pending.version());
        balances(account, "9500.00", "1500.00");
    }

    @Test
    void keysReplayEquivalentRequestsAndRejectChangedRequests() throws Exception {
        UUID account = account("100.00");
        String key = UUID.randomUUID().toString();
        WireRequest request = payment(account, "7.00", "Fixture Idempotent", "0008");
        var first = submit(key, request).andExpect(status().isCreated()).andReturn();
        WireView created = view(first);
        assertThat(first.getResponse().getHeader("Location")).isEqualTo(WIRES + "/" + created.id());
        submit(key, payment(account, "7", "Fixture Idempotent", "0008")).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(created.id().toString()));
        submit(key, payment(account, "8.00", "Fixture Idempotent", "0008")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        submit(key, payment(account, "0", "Fixture Idempotent", "0008")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        balances(account, "93.00", "7.00");
        assertThat(service.events(created.id())).hasSize(3);
    }

    @Test
    void concurrentIdenticalSubmissionsProduceOneWire() throws Exception {
        UUID account = account("100.00");
        String key = UUID.randomUUID().toString();
        WireRequest request = payment(account, "3.00", "Fixture Retry Race", "0009");
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var one = threads.submit(() -> { start.await(); return submit(key, request).andReturn(); });
            var two = threads.submit(() -> { start.await(); return submit(key, request).andReturn(); });
            start.countDown();
            MvcResult a = one.get(15, TimeUnit.SECONDS);
            MvcResult b = two.get(15, TimeUnit.SECONDS);
            assertThat(new int[]{a.getResponse().getStatus(), b.getResponse().getStatus()}).containsExactlyInAnyOrder(200, 201);
            assertThat(view(a).id()).isEqualTo(view(b).id());
        }
        balances(account, "97.00", "3.00");
    }

    @Test
    void duplicatesRequireConfirmationAndExpireAfterTheWindow() throws Exception {
        UUID account = account("100.00");
        WireRequest request = payment(account, "12.00", "Fixture Duplicate", "0010");
        created(request);
        clock.set(BASE_TIME.plusSeconds(86400));
        WireView suspected = created(request);
        assertThat(suspected.status()).isEqualTo(WireStatus.VALIDATED);
        assertThat(suspected.flags()).containsExactly("DUPLICATE_SUSPECTED");
        balances(account, "88.00", "12.00");
        action(suspected.id(), "release", "checker").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SUSPECTED"));
        action(suspected.id(), "confirm-duplicate", "maker").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        clock.set(BASE_TIME.plusSeconds(2 * 86400 + 1));
        assertThat(created(request).flags()).isEmpty();
        balances(account, "64.00", "36.00");
    }

    @Test
    void complianceClearancePreservesDualApprovalAndCanRejectHeldWires() throws Exception {
        UUID account = account("40000.00");
        WireView held = created(payment(account, "11000.00", "fIXTURE SCREENING match", "0011"));
        assertThat(held.status()).isEqualTo(WireStatus.ON_HOLD);
        balances(account, "40000.00", "0.00");
        http.perform(get("/wires/compliance-queue").with(user("compliance").roles("COMPLIANCE")))
                .andExpect(status().isOk()).andExpect(content().string(containsString(held.endToEndId())));
        action(held.id(), "release", "checker").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        decision(held.id(), true).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        action(held.id(), "approve", "checker").andExpect(status().isOk());
        WireView secondHold = created(payment(account, "1.00", "Fixture Screening Match", "0012"));
        decision(secondHold.id(), false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        balances(account, "29000.00", "11000.00");
    }

    @Test
    void screensAgainBeforeApprovalAndReleaseAndUnwindsARejectedHold() throws Exception {
        UUID account = account("20000.00");
        WireView pending = created(payment(account, "11000.00", "Fixture Added Before Approval", "0018"));
        jdbc.update("INSERT INTO sanctions_watchlist VALUES (?)", "fixture added before approval");
        action(pending.id(), "approve", "checker").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ON_HOLD"));
        balances(account, "20000.00", "0.00");
        decision(pending.id(), true).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        action(pending.id(), "approve", "checker").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));

        WireView approved = created(payment(account, "5.00", "Fixture Added Before Release", "0019"));
        jdbc.update("INSERT INTO sanctions_watchlist VALUES (?)", "fixture added before release");
        action(approved.id(), "release", "checker").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ON_HOLD"));
        balances(account, "8995.00", "11005.00");
        decision(approved.id(), false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        balances(account, "9000.00", "11000.00");
    }

    @Test
    void handlesStatusRejectionsAndProtectsOriginalReferences() throws Exception {
        UUID account = account("20.00");
        WireView created = created(payment(account, "10.00", "Fixture Rejection", "0013"));
        action(created.id(), "release", "checker").andExpect(status().isOk());
        inbound("pacs002", WireXmlTest.statusMessage(created.messageId(), "wrong-reference", "RJCT"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORIGINAL_REFERENCE_MISMATCH"));
        String rejected = WireXmlTest.statusMessage(created.messageId(), created.endToEndId(), "RJCT");
        inbound("pacs002", rejected).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        inbound("pacs002", rejected).andExpect(status().isOk());
        balances(account, "20.00", "0.00");
    }

    @Test
    void releasesAnInternationalWireWithoutDomesticRoutingFields() throws Exception {
        UUID usd = UUID.fromString("00000000-0000-4000-8000-000000000102");
        WireView wire = created(new WireRequest(usd, "Fixture International", null, null, null,
                "MHBXZZ00", "GB56ZZZZ00000000000000", new BigDecimal("8.25"), "USD", "Synthetic international"));
        action(wire.id(), "release", "checker").andExpect(status().isOk());
        http.perform(get(WIRES + "/" + wire.id() + "/pacs008").with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<BICFI>MHBXZZ00</BICFI>")))
                .andExpect(content().string(containsString("<Acct>GB56ZZZZ00000000000000</Acct>")));
    }

    @Test
    void checkerRejectionLeavesAPendingWiresBalanceUntouched() throws Exception {
        UUID account = account("20000.00");
        WireView pending = created(payment(account, "12000.00", "Fixture Manual Reject", "0017"));
        action(pending.id(), "reject", "checker").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        balances(account, "20000.00", "0.00");
        assertThat(service.events(pending.id()).getLast().reason()).isEqualTo("CHECKER_REJECTED");
    }

    @Test
    void rejectsFrozenAccountsLowFundsBadInputAndMissingCredentials() throws Exception {
        UUID frozen = UUID.fromString("00000000-0000-4000-8000-000000000103");
        submit(UUID.randomUUID().toString(), payment(frozen, "1", "Fixture Frozen", "0014"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_FROZEN"));
        WireRequest tooLarge = payment(account("8.00"), "9.00", "Fixture Funds", "0014");
        submit(UUID.randomUUID().toString(), tooLarge).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        http.perform(post(WIRES).with(httpBasic("maker", PASSWORD)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(tooLarge)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
        http.perform(get(WIRES)).andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate")).andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        http.perform(get(WIRES).param("page", "-1").with(httpBasic("maker", PASSWORD)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGE"));
        http.perform(get(WIRES + "/not-a-uuid").with(httpBasic("maker", PASSWORD)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        inbound("pacs002", " ".repeat(WireXml.MAX_BYTES + 1)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("XML_TOO_LARGE"));
    }

    @Test
    void rendersRoleQueuesFiltersAndStablePagination() throws Exception {
        UUID account = account("1500000.00");
        for (int index = 0; index <= WireStore.PAGE_SIZE; index++) {
            service.create(UUID.randomUUID().toString(), payment(account, "11000.00", "Fixture Page", "88" + index), "maker");
        }
        var p0 = http.perform(get(WIRES).param("status", "PENDING_APPROVAL").with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(WireStore.PAGE_SIZE))
                .andExpect(jsonPath("$.hasNext").value(true)).andReturn();
        var p1 = http.perform(get(WIRES).param("status", "PENDING_APPROVAL").param("page", "1").with(httpBasic("checker", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].status").value("PENDING_APPROVAL")).andReturn();
        var ids = new HashSet<UUID>();
        for (var item : json.readValue(p0.getResponse().getContentAsByteArray(), WireApi.Page.class).items()) {
            assertThat(ids.add(item.id())).isTrue();
        }
        for (var item : json.readValue(p1.getResponse().getContentAsByteArray(), WireApi.Page.class).items()) {
            assertThat(ids.add(item.id())).isTrue();
        }
        http.perform(get("/wires/approval-queue").with(user("checker").roles("CHECKER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-testid=\"next-page\"")));
        http.perform(get("/wires/approval-queue").with(user("maker").roles("MAKER"))).andExpect(status().isForbidden());
    }

    @Test
    void rendersInlineFormErrorsCsrfAndDetailTimeline() throws Exception {
        UUID account = account("125.00");
        http.perform(get("/wires/new").param("route", "international").with(user("maker").roles("MAKER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-testid=\"creditor-bic\"")));
        http.perform(post("/wires").with(user("maker").roles("MAKER"))).andExpect(status().isForbidden());
        http.perform(post("/wires").with(user("maker").roles("MAKER")).with(csrf())
                        .param("debtorAccountId", account.toString()).param("amount", "bad"))
                .andExpect(status().isBadRequest()).andExpect(content().string(containsString("data-testid=\"error-amount\"")));
        WireView wire = created(payment(account, "25.00", "Fixture Detail", "0015"));
        http.perform(post("/wires/" + wire.id() + "/release").with(user("checker").roles("CHECKER")).with(csrf()))
                .andExpect(redirectedUrl("/wires/" + wire.id()));
        http.perform(get("/wires/" + wire.id()).with(user("checker").roles("CHECKER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-testid=\"pacs008-xml\"")))
                .andExpect(content().string(containsString("data-testid=\"events-timeline\"")));
        http.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/iso/pacs002'].post").exists())
                .andExpect(jsonPath("$.components.securitySchemes.demoToken.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.demoBasic.description").value(startsWith("Deprecated.")))
                .andExpect(jsonPath("$.paths['/api/auth/token'].post.security").doesNotExist());
    }

    /** ET-01 found that a wire approved after its value date was released with that past date (WC-D-007). */
    @Test
    void releasesAWireThatWaitedPastItsValueDateOnTheCurrentOne() throws Exception {
        UUID account = account("20000.00");
        WireView pending = created(payment(account, "10000.01", "Fixture Late Approval", "0021"));
        assertThat(pending.valueDate()).isEqualTo(LocalDate.parse("2026-07-02"));
        clock.set(Instant.parse("2026-07-06T15:00:00Z"));
        action(pending.id(), "approve", "checker").andExpect(status().isOk());
        action(pending.id(), "release", "checker").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED")).andExpect(jsonPath("$.valueDate").value("2026-07-06"));
        assertThat(jdbc.queryForObject("SELECT pacs008 FROM wires WHERE id = ?", String.class, pending.id()))
                .contains("<IntrBkSttlmDt>2026-07-06</IntrBkSttlmDt>");
        assertThat(jdbc.queryForList("SELECT reason FROM wire_events WHERE wire_id = ? ORDER BY id", String.class, pending.id()))
                .contains("VALUE_DATE_ROLLED | 2026-07-02 to 2026-07-06");
        WireView onTime = created(payment(account, "1.00", "Fixture On Time", "0022"));
        action(onTime.id(), "release", "checker").andExpect(jsonPath("$.valueDate").value("2026-07-06"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM wire_events WHERE wire_id = ? AND reason LIKE 'VALUE_DATE_ROLLED%'",
                Integer.class, onTime.id())).isZero();
    }

    /** ET-01 findings WC-D-005, WC-D-008, and WC-D-009 in the operator pages. */
    @Test
    void acceptsOnlyPlainAmountsAndShowsReadablePageErrors() throws Exception {
        UUID account = account("500.00");
        for (String amount : List.of("1e2", "+5", ".5", "5.", "\u0661\u0660\u0660", "\uff15\uff10", "1 000")) {
            http.perform(post("/wires").with(user("maker").roles("MAKER")).with(csrf())
                            .param("debtorAccountId", account.toString()).param("amount", amount))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().string(containsString("Enter the amount in digits, such as 1250.00.")));
        }
        var browser = user("checker").roles("CHECKER");
        http.perform(get("/wires").param("page", "2147483647").with(browser)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Page 2147483648")));
        for (String parameter : List.of("status=FOO", "page=abc")) {
            http.perform(get("/wires?" + parameter).accept(MediaType.TEXT_HTML).with(browser)).andExpect(status().isBadRequest())
                    .andExpect(content().string(containsString("The address has a value this page cannot read.")));
        }
        http.perform(get("/no-such-page").accept(MediaType.TEXT_HTML).with(browser)).andExpect(status().isNotFound())
                .andExpect(content().string(containsString("The page does not exist.")));
        http.perform(get("/api/v1/no-such-resource").accept(MediaType.TEXT_HTML, MediaType.APPLICATION_JSON).with(browser))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.instance").value("/api/v1/no-such-resource"));
        http.perform(get("/no-such-page").with(browser)).andExpect(status().isNotFound()).andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void acceptsATokenForFifteenMinutesWithoutAnotherPasswordCheck() throws Exception {
        String token = token("maker", PASSWORD);
        // The stored hash is not read again, so a token outlives a change to it.
        String hash = jdbc.queryForObject("SELECT password_hash FROM demo_users WHERE username = 'maker'", String.class);
        jdbc.update("UPDATE demo_users SET password_hash = 'unusable' WHERE username = 'maker'");
        try {
            http.perform(get(WIRES).with(bearer(token))).andExpect(status().isOk());
            http.perform(get(WIRES).with(httpBasic("maker", PASSWORD))).andExpect(status().isUnauthorized());
        } finally {
            jdbc.update("UPDATE demo_users SET password_hash = ? WHERE username = 'maker'", hash);
        }
        http.perform(post(WIRES).with(bearer(token)).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(payment(account("10.00"), "1.00", "Fixture Token", "0950"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.createdBy").value("maker"));
        clock.set(BASE_TIME.plusSeconds(900));
        http.perform(get(WIRES).with(bearer(token))).andExpect(status().isOk());
        clock.set(BASE_TIME.plusSeconds(901));
        refused(token);
    }

    @Test
    void refusesTokensThatTheServiceDidNotSign() throws Exception {
        String[] parts = token("maker", PASSWORD).split("\\.");
        var base64 = Base64.getUrlEncoder().withoutPadding();
        String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String promoted = base64.encodeToString(claims.replace("MAKER", "CHECKER").getBytes(StandardCharsets.UTF_8));
        refused(parts[0] + "." + promoted + "." + parts[2]);
        refused(base64.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "." + promoted + ".");
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("a-different-key-with-32-characters".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        refused(parts[0] + "." + promoted + "." + base64.encodeToString(mac.doFinal((parts[0] + "." + promoted).getBytes(StandardCharsets.UTF_8))));
        refused("not-a-token");
    }

    @Test
    void refusesWrongCredentialsAndShortKeys() throws Exception {
        for (String body : List.of("{\"username\":\"maker\",\"password\":\"wrong\"}", "{\"username\":\"nobody\",\"password\":\"wrong\"}")) {
            http.perform(post("/api/auth/token").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
        http.perform(post("/api/auth/token").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"maker\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("password"));
        assertThatThrownBy(() -> new TokenApi.Signing().tokenKey("too-short")).isInstanceOf(IllegalArgumentException.class);
        assertThat(new TokenApi.Signing().tokenKey("").getEncoded()).hasSize(32).isNotEqualTo(new TokenApi.Signing().tokenKey("").getEncoded());
    }

    @Test
    void calculatesCutoffFromInjectedClockAndRealHolidayRows() throws Exception {
        UUID account = account("30.00");
        clock.set(Instant.parse("2026-12-24T20:00:00Z"));
        assertThat(created(payment(account, "1.00", "Fixture Holiday", "0016")).valueDate().toString())
                .isEqualTo("2026-12-29");
    }

    @Test
    void mapsUnexpectedConstraintViolationsToBusinessErrors() throws Exception {
        UUID account = account("20000.00");
        WireView pending = created(payment(account, "11000.00", "Fixture Constraint", "0020"));
        // Temporary constraints stand in for an application check that is missing or wrong.
        jdbc.execute("ALTER TABLE wires ADD CONSTRAINT fixture_no_approval CHECK (creditor_name <> 'Fixture Constraint' OR status <> 'APPROVED')");
        jdbc.execute("CREATE UNIQUE INDEX fixture_one_wire ON wires (creditor_name) WHERE creditor_name = 'Fixture Constraint'");
        try {
            action(pending.id(), "approve", "checker").andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("DATA_RULE_VIOLATION"))
                    .andExpect(content().string(not(containsString("fixture_no_approval"))));
            submit(UUID.randomUUID().toString(), payment(account, "1.00", "Fixture Constraint", "0021"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DATA_CONFLICT"));
            http.perform(post("/wires/" + pending.id() + "/approve").with(user("checker").roles("CHECKER")).with(csrf()))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().string(containsString("Wire unavailable")));
        } finally {
            jdbc.execute("DROP INDEX fixture_one_wire");
            jdbc.execute("ALTER TABLE wires DROP CONSTRAINT fixture_no_approval");
        }
        assertThat(service.get(pending.id()).status()).isEqualTo(WireStatus.PENDING_APPROVAL);
        balances(account, "20000.00", "0.00");
    }

    @Test
    void keepsQaFixtureRoutesOutOfTheDefaultProfileAndTheServiceJar() throws Exception {
        for (var request : List.of(post("/qa-fixtures/accounts"), post("/qa-fixtures/watchlist"),
                post("/qa-fixtures/settlement-files/2026-07-02"),
                put("/qa-fixtures/clock"), delete("/qa-fixtures/clock"))) {
            http.perform(request.with(user("maker").roles("MAKER")).with(csrf())
                            .header("X-WireCheck-QA-Key", "k".repeat(40))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNotFound());
        }
        // The service JAR is built from target/classes, so anything compiled to test-classes stays out of it.
        assertThat(QaApplication.class.getProtectionDomain().getCodeSource().getLocation().getPath())
                .endsWith("/test-classes/");
    }

    @Test
    void writesEachMovementOnceAndCatchesUpOnMissedNights(@TempDir Path directory) throws Exception {
        var job = new SettlementJob(store, calendar, clock, directory);
        UUID account = account("1000.00");
        // Friday before and after cutoff, then Monday, which is Labour Day, and Wednesday.
        WireView friday = settled(account, "10.00", "2026-09-04T18:59:59Z");
        WireView late = settled(account, "20.00", "2026-09-04T19:00:00Z");
        WireView holiday = settled(account, "30.00", "2026-09-07T15:00:00Z");
        WireView returned = settled(account, "40.00", "2026-09-09T15:00:00Z");
        inbound("pacs004", WireXmlTest.returnMessage(returned.messageId(), returned.endToEndId(), "40.00", "CAD")).andExpect(status().isOk());

        clock.set(Instant.parse("2026-09-04T18:59:59Z"));
        assertThatThrownBy(() -> job.write(LocalDate.parse("2026-09-04"))).isInstanceOf(IllegalArgumentException.class);
        clock.set(Instant.parse("2026-09-05T02:00:00Z"));
        job.write(LocalDate.parse("2026-09-04"));
        clock.set(Instant.parse("2026-09-10T02:00:00Z"));
        assertThatThrownBy(() -> job.write(LocalDate.parse("2026-09-07"))).isInstanceOf(IllegalArgumentException.class);
        job.writeDueFiles();

        assertThat(files(directory).keySet()).containsExactly("WIRESETL.D20260904.dat", "WIRESETL.D20260908.dat", "WIRESETL.D20260909.dat");
        var written = files(directory);
        assertThat(written.get("WIRESETL.D20260904.dat")).contains(friday.messageId()).doesNotContain(late.messageId());
        assertThat(written.get("WIRESETL.D20260908.dat")).contains(late.messageId(), holiday.messageId()).doesNotContain(friday.messageId());
        assertThat(written.get("WIRESETL.D20260909.dat").lines().map(line -> line.substring(0, 1))).containsExactly("H", "D", "R", "T");
        assertThat(written.get("WIRESETL.D20260909.dat")).contains("D0000001" + returned.messageId(), "R0000002" + returned.endToEndId());
        var total = jdbc.queryForMap("""
                SELECT count(*) AS wires, (sum(w.amount) * 100)::bigint AS cents FROM wires w JOIN wire_events e ON e.wire_id = w.id
                WHERE e.to_status = 'SETTLED' AND e.occurred_at >= '2026-09-04T19:00:00Z' AND e.occurred_at < '2026-09-08T19:00:00Z'
                """);
        assertThat(written.get("WIRESETL.D20260908.dat").lines().toList().getLast().stripTrailing())
                .isEqualTo("T%07d0000000%015d".formatted(total.get("wires"), total.get("cents"))).isEqualTo("T00000020000000000000000005000");

        inbound("pacs004", WireXmlTest.returnMessage(friday.messageId(), friday.endToEndId(), "10.00", "CAD")).andExpect(status().isOk());
        job.writeDueFiles();
        assertThat(files(directory)).as("A later run or return never changes a written file").isEqualTo(written);

        // That return is a movement of the next open business date, so the next file has it without a detail.
        clock.set(Instant.parse("2026-09-11T02:00:00Z"));
        job.writeDueFiles();
        assertThat(files(directory).get("WIRESETL.D20260910.dat").lines().map(line -> line.substring(0, 1))).containsExactly("H", "R", "T");
        assertThat(files(directory).get("WIRESETL.D20260910.dat")).contains("R0000001" + friday.endToEndId(), friday.id() + "20260904" + "20260904");
    }

    @Test
    void startsFromTheFirstSettlementWhenNoFileExists(@TempDir Path directory) throws Exception {
        WireView wire = settled(account("10.00"), "1.00", "2026-06-15T15:00:00Z");
        clock.set(Instant.parse("2026-06-17T02:00:00Z"));
        new SettlementJob(store, calendar, clock, directory).writeDueFiles();
        var written = files(directory);
        assertThat(written.keySet()).containsExactly("WIRESETL.D20260615.dat", "WIRESETL.D20260616.dat");
        assertThat(written.get("WIRESETL.D20260615.dat")).contains(wire.messageId());
        assertThat(written.get("WIRESETL.D20260616.dat").lines()).hasSize(2);
    }

    private String token(String username, String password) throws Exception {
        var response = http.perform(post("/api/auth/token").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(new TokenApi.Credentials(username, password))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.tokenType").value("Bearer")).andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).get("accessToken").asText();
    }

    private static RequestPostProcessor bearer(String token) {
        return request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
    }

    private void refused(String token) throws Exception {
        http.perform(get(WIRES).with(bearer(token))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")));
    }

    private static Map<String, String> files(Path directory) throws Exception {
        var content = new TreeMap<String, String>();
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                content.put(file.getFileName().toString(), Files.readString(file, StandardCharsets.US_ASCII));
            }
        }
        return content;
    }

    private WireView settled(UUID account, String amount, String instant) throws Exception {
        clock.set(Instant.parse(instant));
        WireView wire = created(payment(account, amount, "Fixture Settlement", "0900"));
        action(wire.id(), "release", "checker").andExpect(status().isOk());
        inbound("pacs002", WireXmlTest.statusMessage(wire.messageId(), wire.endToEndId(), "ACSC")).andExpect(status().isOk());
        return wire;
    }

    private int approveAfter(CountDownLatch start, UUID id) throws Exception {
        start.await();
        return action(id, "approve", "checker").andReturn().getResponse().getStatus();
    }

    private ResultActions decision(UUID id, boolean clear) throws Exception {
        return http.perform(post(WIRES + "/" + id + "/compliance-decision").with(httpBasic("compliance", PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(new WireApi.ComplianceDecision(clear, "Synthetic review"))));
    }

    private ResultActions action(UUID id, String action, String role) throws Exception {
        return http.perform(post(WIRES + "/" + id + "/" + action).with(httpBasic(role, PASSWORD)));
    }

    private ResultActions inbound(String type, String xml) throws Exception {
        return http.perform(post("/api/v1/iso/" + type).with(httpBasic("compliance", PASSWORD))
                .contentType(MediaType.APPLICATION_XML).content(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private WireView created(WireRequest payment) throws Exception {
        return view(submit(UUID.randomUUID().toString(), payment).andExpect(status().isCreated()).andReturn());
    }

    private ResultActions submit(String key, WireRequest payment) throws Exception {
        return http.perform(post(WIRES).with(httpBasic("maker", PASSWORD)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payment)));
    }

    private WireView view(MvcResult result) throws Exception {
        return json.readValue(result.getResponse().getContentAsByteArray(), WireView.class);
    }

    private static WireRequest payment(UUID account, String amount, String creditor, String destination) {
        return new WireRequest(account, creditor, "000", "00002", destination, null, null,
                new BigDecimal(amount), "CAD", "Synthetic test payment");
    }

    private UUID account(String amount) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts (id,institution,transit,account_number,holder_name,currency,available_balance,status)
                VALUES (?, '000','00009',?,'MHB Test Fixture','CAD',?,'ACTIVE')
                """, id, Integer.toString(ACCOUNT_NUMBER.incrementAndGet()), new BigDecimal(amount));
        return id;
    }

    private void balances(UUID id, String available, String reserved) {
        Account result = service.account(id);
        assertThat(result.availableBalance()).isEqualByComparingTo(available);
        assertThat(result.reservedBalance()).isEqualByComparingTo(reserved);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TimeConfiguration {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(BASE_TIME);

        void set(Instant value) { now.set(value); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return now.get(); }
    }
}
