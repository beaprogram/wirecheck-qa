package com.wirecheck;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class WireStore {
    static final int PAGE_SIZE = 20;
    private final JdbcClient jdbc;

    WireStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Wire> findByKey(String key) {
        return jdbc.sql("SELECT * FROM wires WHERE idempotency_key = :key")
                .param("key", key).query(WireStore::wire).optional();
    }

    Optional<Wire> findByMessage(String messageId) {
        return jdbc.sql("SELECT * FROM wires WHERE message_id = :id")
                .param("id", messageId).query(WireStore::wire).optional();
    }

    Optional<Wire> find(UUID id) {
        return jdbc.sql("SELECT * FROM wires WHERE id = :id").param("id", id).query(WireStore::wire).optional();
    }

    void lockIdempotencyKey(String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key).query((row, index) -> true).single();
    }

    boolean hasDuplicate(WireRequest request, Instant since, Instant now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM wires WHERE debtor_account_id = :debtor
                  AND destination_key = :destination AND amount = :amount AND currency = :currency
                  AND created_at BETWEEN :since AND :now)
                """).param("debtor", request.debtorAccountId()).param("destination", request.destinationKey())
                .param("amount", request.amount()).param("currency", request.currency())
                .param("since", timestamp(since)).param("now", timestamp(now)).query(Boolean.class).single();
    }

    boolean isHoliday(LocalDate date) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM business_holidays WHERE holiday_date = :day)")
                .param("day", date).query(Boolean.class).single();
    }

    boolean isWatchlisted(String normalizedName) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM sanctions_watchlist WHERE normalized_name = :name)")
                .param("name", normalizedName).query(Boolean.class).single();
    }

    int watchlistEntries() {
        return jdbc.sql("SELECT count(*) FROM sanctions_watchlist").query(Integer.class).single();
    }

    List<LocalDate> holidays() {
        return jdbc.sql("SELECT holiday_date FROM business_holidays ORDER BY holiday_date").query(LocalDate.class).list();
    }

    String schemaVersion() {
        return jdbc.sql("SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1")
                .query(String.class).single();
    }

    boolean isScreeningCleared(UUID wireId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM wire_events WHERE wire_id = :id AND from_status = 'ON_HOLD'
                  AND starts_with(reason, 'COMPLIANCE_CLEARED | '))
                """).param("id", wireId).query(Boolean.class).single();
    }

    Optional<Account> account(UUID id, boolean lock) {
        String sql = lock ? "SELECT * FROM accounts WHERE id = :id FOR UPDATE" : "SELECT * FROM accounts WHERE id = :id";
        return jdbc.sql(sql).param("id", id).query(WireStore::account).optional();
    }

    List<Account> accounts() {
        return jdbc.sql("SELECT * FROM accounts ORDER BY holder_name, id").query(WireStore::account).list();
    }

    void reserve(Wire wire) {
        UUID accountId = wire.payment().debtorAccountId();
        account(accountId, true).orElseThrow().requireAvailableFor(wire.payment());
        changeBalance("available_balance = available_balance - :amount, reserved_balance = reserved_balance + :amount",
                wire, "");
    }

    void debitReservation(Wire wire) {
        if (!account(wire.payment().debtorAccountId(), true).orElseThrow().status().equals("ACTIVE")) {
            throw WireProblem.conflict("ACCOUNT_FROZEN", "The debtor account is frozen.");
        }
        changeBalance("reserved_balance = reserved_balance - :amount", wire, " AND reserved_balance >= :amount");
    }

    void cancelReservation(Wire wire) {
        changeBalance("available_balance = available_balance + :amount, reserved_balance = reserved_balance - :amount",
                wire, " AND reserved_balance >= :amount");
    }

    void credit(Wire wire) {
        changeBalance("available_balance = available_balance + :amount", wire, "");
    }

    private void changeBalance(String assignment, Wire wire, String condition) {
        int changed = jdbc.sql("UPDATE accounts SET " + assignment + " WHERE id = :id" + condition)
                .param("id", wire.payment().debtorAccountId()).param("amount", wire.payment().amount()).update();
        if (changed != 1) {
            throw WireProblem.conflict("RESERVATION_MISSING", "The expected reservation is unavailable.");
        }
    }

    void insert(Wire wire, String key) {
        WireRequest payment = wire.payment();
        jdbc.sql("""
                INSERT INTO wires (id, idempotency_key, request_hash, message_id, end_to_end_id,
                    debtor_account_id, creditor_name, creditor_institution, creditor_transit, creditor_account,
                    creditor_bic, creditor_iban, destination_key, amount, currency, purpose, value_date,
                    status, duplicate_suspected, created_by, created_at, updated_at)
                VALUES (:id, :key, :hash, :message, :endToEnd, :debtor, :name, :institution, :transit,
                    :account, :bic, :iban, :destination, :amount, :currency, :purpose, :valueDate,
                    :status, :duplicate, :actor, :now, :now)
                """)
                .param("id", wire.id()).param("key", key).param("hash", wire.requestHash())
                .param("message", wire.messageId()).param("endToEnd", wire.endToEndId())
                .param("debtor", payment.debtorAccountId()).param("name", payment.creditorName())
                .param("institution", payment.creditorInstitution()).param("transit", payment.creditorTransit())
                .param("account", payment.creditorAccount()).param("bic", payment.creditorBic()).param("iban", payment.creditorIban())
                .param("destination", payment.destinationKey()).param("amount", payment.amount())
                .param("currency", payment.currency()).param("purpose", payment.purpose()).param("valueDate", wire.valueDate())
                .param("status", wire.status().name()).param("duplicate", wire.duplicateSuspected())
                .param("actor", wire.createdBy()).param("now", timestamp(wire.createdAt())).update();
    }

    void updateState(Wire wire, WireStatus next, WireStatus resume, String approvedBy, boolean duplicateConfirmed,
                     String xml, Instant now) {
        int changed = jdbc.sql("""
                UPDATE wires SET status = :status, hold_resume_status = :resume, approved_by = :approvedBy,
                    duplicate_confirmed = :confirmed, pacs008 = :xml, updated_at = :now, version = version + 1
                WHERE id = :id AND version = :version
                """).param("id", wire.id()).param("version", wire.version()).param("status", next.name())
                .param("resume", resume == null ? null : resume.name()).param("approvedBy", approvedBy)
                .param("confirmed", duplicateConfirmed).param("xml", xml).param("now", timestamp(now)).update();
        if (changed == 0) {
            throw WireProblem.conflict("CONCURRENT_MODIFICATION", "The wire changed. Reload it and retry.");
        }
    }

    /** Changes only the date, so the version check of the status change that follows still guards the wire. */
    void rollValueDate(UUID id, LocalDate valueDate) {
        jdbc.sql("UPDATE wires SET value_date = :valueDate WHERE id = :id").param("id", id).param("valueDate", valueDate).update();
    }

    void event(UUID id, WireStatus from, WireStatus to, String actor, String reason, Instant now) {
        jdbc.sql("""
                INSERT INTO wire_events (wire_id, from_status, to_status, actor, reason, occurred_at)
                VALUES (:id, :previous, :next, :actor, :reason, :now)
                """).param("id", id).param("previous", from == null ? null : from.name())
                .param("next", to.name()).param("actor", actor).param("reason", reason).param("now", timestamp(now)).update();
    }

    List<WireEvent> events(UUID id) {
        return jdbc.sql("SELECT * FROM wire_events WHERE wire_id = :id ORDER BY id").param("id", id)
                .query((rs, i) -> new WireEvent(rs.getLong("id"), status(rs.getString("from_status")),
                        status(rs.getString("to_status")), rs.getString("actor"), rs.getString("reason"),
                        rs.getObject("occurred_at", OffsetDateTime.class).toInstant())).list();
    }

    /** Wires that settled or were returned in a period, whatever happened to them later. The end is not included. */
    List<SettlementFile.Movement> movements(WireStatus status, Instant from, Instant to) {
        return jdbc.sql("""
                SELECT w.*, a.institution AS debtor_institution, a.transit AS debtor_transit,
                    a.account_number AS debtor_account, e.occurred_at, e.reason, s.occurred_at AS settled_at
                FROM wires w JOIN wire_events e ON e.wire_id = w.id
                JOIN wire_events s ON s.wire_id = w.id AND s.to_status = 'SETTLED'
                JOIN accounts a ON a.id = w.debtor_account_id
                WHERE e.to_status = :status AND e.occurred_at >= :from AND e.occurred_at < :to
                ORDER BY e.occurred_at, w.message_id
                """).param("status", status.name()).param("from", timestamp(from)).param("to", timestamp(to))
                .query((rs, i) -> new SettlementFile.Movement(wire(rs, i), rs.getString("debtor_institution"),
                        rs.getString("debtor_transit"), rs.getString("debtor_account"),
                        rs.getObject("occurred_at", OffsetDateTime.class).toInstant(), rs.getString("reason"),
                        rs.getObject("settled_at", OffsetDateTime.class).toInstant())).list();
    }

    Optional<Instant> firstSettlement() {
        return jdbc.sql("SELECT occurred_at FROM wire_events WHERE to_status = 'SETTLED' ORDER BY occurred_at LIMIT 1")
                .query((rs, i) -> rs.getObject("occurred_at", OffsetDateTime.class).toInstant()).optional();
    }

    List<Wire> page(WireStatus status, int page) {
        return filtered("SELECT * FROM wires", status,
                " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("limit", PAGE_SIZE + 1).param("offset", (long) page * PAGE_SIZE)
                .query(WireStore::wire).list();
    }

    private JdbcClient.StatementSpec filtered(String prefix, WireStatus status, String suffix) {
        if (status == null) {
            return jdbc.sql(prefix + suffix);
        }
        return jdbc.sql(prefix + " WHERE status = :status" + suffix).param("status", status.name());
    }

    private static Wire wire(ResultSet rs, int index) throws SQLException {
        var payment = new WireRequest(rs.getObject("debtor_account_id", UUID.class), rs.getString("creditor_name"),
                rs.getString("creditor_institution"), rs.getString("creditor_transit"), rs.getString("creditor_account"),
                rs.getString("creditor_bic"), rs.getString("creditor_iban"), rs.getBigDecimal("amount"),
                rs.getString("currency"), rs.getString("purpose"));
        return new Wire(rs.getObject("id", UUID.class), rs.getString("request_hash"), rs.getString("message_id"),
                rs.getString("end_to_end_id"), payment, rs.getObject("value_date", LocalDate.class),
                status(rs.getString("status")), status(rs.getString("hold_resume_status")),
                rs.getBoolean("duplicate_suspected"), rs.getBoolean("duplicate_confirmed"),
                rs.getString("created_by"), rs.getString("approved_by"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getLong("version"), rs.getString("pacs008"));
    }

    private static Account account(ResultSet rs, int index) throws SQLException {
        return new Account(rs.getObject("id", UUID.class), rs.getString("institution"), rs.getString("transit"),
                rs.getString("account_number"), rs.getString("holder_name"), rs.getString("currency"),
                rs.getBigDecimal("available_balance"), rs.getBigDecimal("reserved_balance"), rs.getString("status"));
    }

    private static WireStatus status(String value) {
        return value == null ? null : WireStatus.valueOf(value);
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
