package com.wirecheck;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Applies each migration checkpoint separately, as a release would. */
@Testcontainers
class MigrationOrderTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16.16");
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyDatabase() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.execute("DROP SCHEMA public CASCADE");
        jdbc.execute("CREATE SCHEMA public");
    }

    @Test
    void createsTheProtectedSchemaBeforeTheDemoData() {
        migrateTo("1");
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class))
                .containsExactlyInAnyOrder("accounts", "business_holidays", "demo_users", "flyway_schema_history",
                        "sanctions_watchlist", "wire_events", "wires");
        assertThat(count("demo_users") + count("accounts") + count("sanctions_watchlist") + count("business_holidays")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_trigger WHERE tgname = 'wire_events_append_only'", Integer.class)).isEqualTo(1);

        migrateTo("latest");
        assertThat(jdbc.queryForList("SELECT username FROM demo_users", String.class))
                .containsExactlyInAnyOrder("maker", "checker", "compliance");
        assertThat(count("accounts")).isEqualTo(4);
        assertThat(count("sanctions_watchlist")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class))
                .containsExactly("1", "2", "3");
    }

    @Test
    void keepsExistingWiresBalancesAndAuditWhenALaterMigrationRuns() {
        migrateTo("1");
        UUID account = UUID.randomUUID();
        UUID wire = UUID.randomUUID();
        jdbc.update("INSERT INTO demo_users VALUES ('earlier-maker', 'unused', 'MAKER')");
        jdbc.update("INSERT INTO accounts VALUES (?, '000', '00009', '00000009', 'MHB Earlier Fixture', 'CAD', 900.00, 100.00, 'ACTIVE')", account);
        jdbc.update("""
                INSERT INTO wires (id, idempotency_key, request_hash, message_id, end_to_end_id, debtor_account_id, creditor_name,
                    creditor_institution, creditor_transit, creditor_account, destination_key, amount, currency, purpose,
                    value_date, status, created_by, created_at, updated_at, version)
                VALUES (?, 'earlier-key', repeat('0', 64), 'M-EARLIER', 'E-EARLIER', ?, 'Fixture Earlier', '000', '00002', '1',
                    'domestic:000:00002:1', 100.00, 'CAD', 'Synthetic', '2026-07-02', 'APPROVED', 'earlier-maker', now(), now(), 2)
                """, wire, account);
        jdbc.update("INSERT INTO wire_events (wire_id, to_status, actor, reason, occurred_at) VALUES (?, 'RECEIVED', 'earlier-maker', 'WIRE_RECEIVED', now())", wire);
        var before = snapshot(account, wire);

        migrateTo("latest");

        assertThat(snapshot(account, wire)).isEqualTo(before);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM wire_events WHERE wire_id = ?", wire))
                .hasStackTraceContaining("wire_events is append-only");
    }

    @Test
    void refusesToContinueWhenAnAppliedMigrationHasChanged() {
        migrateTo("1");
        jdbc.update("UPDATE flyway_schema_history SET checksum = checksum + 1 WHERE version = '1'");
        assertThatThrownBy(() -> migrateTo("latest")).isInstanceOf(FlywayValidateException.class);
        assertThat(count("demo_users")).isZero();
    }

    private static void migrateTo(String version) {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .target(version).load().migrate();
    }

    private String snapshot(UUID account, UUID wire) {
        return jdbc.queryForObject("SELECT row_to_json(a)::text FROM accounts a WHERE id = ?", String.class, account)
                + jdbc.queryForObject("SELECT row_to_json(w)::text FROM wires w WHERE id = ?", String.class, wire)
                + jdbc.queryForList("SELECT row_to_json(e)::text FROM wire_events e WHERE wire_id = ? ORDER BY id", String.class, wire);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
