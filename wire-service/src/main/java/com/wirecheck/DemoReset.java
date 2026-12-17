package com.wirecheck;

import io.swagger.v3.oas.annotations.Operation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Returns a hosted demo to its seed. The route exists only when the demo has a reset user. */
@RestController
@ConditionalOnExpression("'${wirecheck.reset.password-hash}' != ''")
class DemoReset {
    private static final Logger LOG = LoggerFactory.getLogger(DemoReset.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final MachineUsers users;
    private final SettlementJob settlements;

    DemoReset(JdbcTemplate jdbc, TransactionTemplate transaction, MachineUsers users, SettlementJob settlements) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.users = users;
        this.settlements = settlements;
    }

    @PostMapping("/api/v1/demo-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete every wire and restore the seeded demo data")
    void reset() throws IOException {
        // One transaction, so a visitor sees the old data or the seed, and a failure changes nothing.
        transaction.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '10s'");
            jdbc.execute("ALTER TABLE wire_events DISABLE TRIGGER wire_events_append_only");
            jdbc.execute("TRUNCATE wire_events, wires, accounts, demo_users, sanctions_watchlist, business_holidays RESTART IDENTITY");
            jdbc.execute("ALTER TABLE wire_events ENABLE TRIGGER wire_events_append_only");
            var seed = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__synthetic_demo_data.sql"));
            seed.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
            jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
                seed.populate(connection);
                return null;
            });
            users.apply();
        });
        settlements.deleteFiles();
        LOG.info("Restored the seeded demo data");
    }
}
