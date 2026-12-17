package com.wirecheck;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WireService {
    private final WireStore store;
    private final WireValidation validation;
    private final BusinessCalendar calendar;
    private final Screening screening;
    private final WireXml messages;
    private final ObjectMapper json;
    private final Clock clock;

    WireService(WireStore store, WireValidation validation, BusinessCalendar calendar, Screening screening,
                WireXml messages, ObjectMapper json, Clock clock) {
        this.store = store;
        this.validation = validation;
        this.calendar = calendar;
        this.screening = screening;
        this.messages = messages;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public Creation create(String key, WireRequest input, String actor) {
        if (key == null || !key.matches("[!-~]{1,128}")) {
            throw WireProblem.invalid("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key",
                    "Supply a visible ASCII Idempotency-Key of up to 128 characters.");
        }
        store.lockIdempotencyKey(key);
        var prior = store.findByKey(key);
        WireRequest payment;
        try {
            payment = validation.normalize(input);
        } catch (WireProblem problem) {
            if (prior.isPresent()) {
                throw idempotencyConflict();
            }
            throw problem;
        }
        String hash = fingerprint(payment);
        if (prior.isPresent()) {
            Wire existing = prior.orElseThrow();
            if (!existing.createdBy().equals(actor) || !existing.requestHash().equals(hash)) {
                throw idempotencyConflict();
            }
            return new Creation(existing, true);
        }

        Account account = store.account(payment.debtorAccountId(), true).orElseThrow(
                () -> WireProblem.missing("ACCOUNT_NOT_FOUND", "The debtor account does not exist."));
        account.requireAvailableFor(payment);
        Instant now = clock.instant();
        UUID id = UUID.randomUUID();
        String idToken = id.toString().replace("-", "");
        boolean duplicate = screening.potentialDuplicate(payment, now);
        Wire wire = new Wire(id, hash, "M" + idToken, "E" + idToken, payment, calendar.valueDate(now),
                WireStatus.RECEIVED, null, duplicate, false, actor, null, now, now, 0, null);

        store.insert(wire, key);
        store.event(id, null, WireStatus.RECEIVED, actor, "WIRE_RECEIVED", now);
        wire = move(wire, WireStatus.VALIDATED, actor, "WIRE_VALIDATED", now);
        if (duplicate) {
            store.event(id, wire.status(), wire.status(), actor, "DUPLICATE_SUSPECTED", now);
        }
        return new Creation(progressValidated(wire, actor, now), false);
    }

    @Transactional
    public Wire approve(UUID id, String actor) {
        Wire wire = get(id);
        if (wire.createdBy().equals(actor)) {
            throw WireProblem.forbidden("SELF_APPROVAL", "The creator cannot approve this wire.");
        }
        requireDuplicateCleared(wire);
        requireState(wire, WireStatus.PENDING_APPROVAL);
        Instant now = clock.instant();
        wire = screenForHold(wire, actor, now);
        if (wire.status() == WireStatus.ON_HOLD) {
            return wire;
        }
        Wire approved = change(wire, WireStatus.APPROVED, null, actor, wire.duplicateConfirmed(), wire.pacs008(),
                actor, "CHECKER_APPROVED", now);
        store.reserve(approved);
        return approved;
    }

    @Transactional
    public Wire reject(UUID id, String actor, String reason) {
        Wire wire = get(id);
        requireState(wire, WireStatus.VALIDATED, WireStatus.PENDING_APPROVAL);
        return move(wire, WireStatus.REJECTED, actor, auditReason("CHECKER_REJECTED", reason), clock.instant());
    }

    @Transactional
    public Wire release(UUID id, String actor) {
        Wire wire = get(id);
        requireDuplicateCleared(wire);
        requireState(wire, WireStatus.APPROVED);
        Instant now = clock.instant();
        wire = screenForHold(wire, actor, now);
        if (wire.status() == WireStatus.ON_HOLD) {
            return wire;
        }
        wire = rollValueDate(wire, actor, now);
        String xml = messages.creditTransfer(wire, account(wire.payment().debtorAccountId()), now);
        Wire released = change(wire, WireStatus.RELEASED, null, wire.approvedBy(), wire.duplicateConfirmed(),
                xml, actor, "WIRE_RELEASED", now);
        store.debitReservation(released);
        return released;
    }

    /** A wire that waited past its value date settles on the current one, so its message and file never carry a past date. */
    private Wire rollValueDate(Wire wire, String actor, Instant now) {
        LocalDate current = calendar.valueDate(now);
        if (!wire.valueDate().isBefore(current)) {
            return wire;
        }
        store.rollValueDate(wire.id(), current);
        store.event(wire.id(), wire.status(), wire.status(), actor, "VALUE_DATE_ROLLED | " + wire.valueDate() + " to " + current, now);
        return new Wire(wire.id(), wire.requestHash(), wire.messageId(), wire.endToEndId(), wire.payment(), current,
                wire.status(), wire.holdResumeStatus(), wire.duplicateSuspected(), wire.duplicateConfirmed(), wire.createdBy(),
                wire.approvedBy(), wire.createdAt(), wire.updatedAt(), wire.version(), wire.pacs008());
    }

    @Transactional
    public Wire confirmDuplicate(UUID id, String actor) {
        Wire wire = get(id);
        if (!wire.createdBy().equals(actor)) {
            throw WireProblem.forbidden("DUPLICATE_CONFIRMATION_FORBIDDEN", "The creator must confirm the duplicate.");
        }
        if (!wire.duplicateSuspected()) {
            throw WireProblem.conflict("DUPLICATE_NOT_SUSPECTED", "No duplicate confirmation is needed.");
        }
        if (wire.duplicateConfirmed()) {
            return wire;
        }
        requireState(wire, WireStatus.VALIDATED, WireStatus.ON_HOLD);
        Instant now = clock.instant();
        store.updateState(wire, wire.status(), wire.holdResumeStatus(), wire.approvedBy(), true, wire.pacs008(), now);
        store.event(id, wire.status(), wire.status(), actor, "DUPLICATE_CONFIRMED", now);
        Wire confirmed = get(id);
        return confirmed.status() == WireStatus.VALIDATED ? progressValidated(confirmed, actor, now) : confirmed;
    }

    @Transactional
    public Wire complianceDecision(UUID id, String actor, boolean clear, String reason) {
        Wire wire = get(id);
        requireState(wire, WireStatus.ON_HOLD);
        String note = WireValidation.required(reason, "reason", 250);
        Instant now = clock.instant();
        if (!clear) {
            Wire rejected = move(wire, WireStatus.REJECTED, actor, "COMPLIANCE_REJECTED | " + note, now);
            if (wire.holdResumeStatus() == WireStatus.APPROVED) {
                store.cancelReservation(wire);
            }
            return rejected;
        }
        Wire resumed = move(wire, wire.holdResumeStatus(), actor, "COMPLIANCE_CLEARED | " + note, now);
        if (resumed.status() == WireStatus.RECEIVED) {
            resumed = move(resumed, WireStatus.VALIDATED, actor, "WIRE_VALIDATED", now);
        }
        return resumed.status() == WireStatus.VALIDATED ? progressValidated(resumed, actor, now) : resumed;
    }

    @Transactional
    public Wire applyStatusReport(String xml, String actor) {
        var report = messages.statusReport(xml);
        Wire wire = matchOriginal(report.messageId(), report.endToEndId());
        if (wire.status() == report.target() && wire.pacs008() != null) {
            return wire;
        }
        requireState(wire, WireStatus.RELEASED);
        Wire updated = move(wire, report.target(), actor, "PACS002_" + report.target(), clock.instant());
        if (updated.status() == WireStatus.REJECTED) {
            store.credit(updated);
        }
        return updated;
    }

    @Transactional
    public Wire applyReturn(String xml, String actor) {
        var report = messages.returnReport(xml);
        Wire wire = matchOriginal(report.messageId(), report.endToEndId());
        if (!report.currency().equals(wire.payment().currency()) || report.amount().compareTo(wire.payment().amount()) != 0) {
            throw WireProblem.conflict("RETURN_AMOUNT_MISMATCH", "The return must match the full wire amount and currency.");
        }
        if (wire.status() == WireStatus.RETURNED) {
            return wire;
        }
        requireState(wire, WireStatus.SETTLED);
        String reason = WireValidation.required(report.reason(), "returnReason", 35);
        Wire returned = move(wire, WireStatus.RETURNED, actor, "PACS004_RETURNED | " + reason, clock.instant());
        store.credit(returned);
        return returned;
    }

    Wire get(UUID id) {
        return store.find(id).orElseThrow(() -> WireProblem.missing("WIRE_NOT_FOUND", "The wire does not exist."));
    }

    List<WireEvent> events(UUID id) {
        get(id);
        return store.events(id);
    }

    String creditTransfer(UUID id) {
        String xml = get(id).pacs008();
        if (xml == null) {
            throw WireProblem.conflict("PACS008_UNAVAILABLE", "The credit transfer message is generated on release.");
        }
        return xml;
    }

    Account account(UUID id) {
        return store.account(id, false).orElseThrow(
                () -> WireProblem.missing("ACCOUNT_NOT_FOUND", "The debtor account does not exist."));
    }

    List<Account> accounts() {
        return store.accounts();
    }

    Page page(WireStatus status, int page) {
        if (page < 0) {
            throw WireProblem.invalid("INVALID_PAGE", "page", "Page must be zero or greater.");
        }
        List<Wire> rows = store.page(status, page);
        boolean more = rows.size() > WireStore.PAGE_SIZE;
        return new Page(more ? rows.subList(0, WireStore.PAGE_SIZE) : rows, page, more);
    }

    private Wire progressValidated(Wire wire, String actor, Instant now) {
        wire = screenForHold(wire, actor, now);
        if (wire.status() == WireStatus.ON_HOLD || wire.duplicateBlocksProcessing()) {
            return wire;
        }
        if (wire.needsChecker()) {
            return move(wire, WireStatus.PENDING_APPROVAL, actor, "DUAL_APPROVAL_REQUIRED", now);
        }
        Wire approved = move(wire, WireStatus.APPROVED, actor, "STRAIGHT_THROUGH_APPROVAL", now);
        store.reserve(approved);
        return approved;
    }

    private Wire screenForHold(Wire wire, String actor, Instant now) {
        if (!screening.watchlistHit(wire.payment().creditorName()) || store.isScreeningCleared(wire.id())) {
            return wire;
        }
        return change(wire, WireStatus.ON_HOLD, wire.status(), wire.approvedBy(), wire.duplicateConfirmed(),
                wire.pacs008(), actor, "SANCTIONS_MATCH", now);
    }

    private Wire move(Wire wire, WireStatus next, String actor, String reason, Instant now) {
        return change(wire, next, null, wire.approvedBy(), wire.duplicateConfirmed(), wire.pacs008(), actor, reason, now);
    }

    private Wire change(Wire wire, WireStatus next, WireStatus resume, String approver, boolean confirmed,
                        String xml, String actor, String reason, Instant now) {
        wire.status().requireTransitionTo(next);
        store.updateState(wire, next, resume, approver, confirmed, xml, now);
        store.event(wire.id(), wire.status(), next, actor, reason, now);
        return get(wire.id());
    }

    private Wire matchOriginal(String message, String endToEnd) {
        Wire wire = store.findByMessage(message).orElseThrow(
                () -> WireProblem.missing("ORIGINAL_WIRE_NOT_FOUND", "The original message ID is unknown."));
        if (!wire.endToEndId().equals(endToEnd)) {
            throw WireProblem.conflict("ORIGINAL_REFERENCE_MISMATCH", "The original end-to-end ID does not match.");
        }
        return wire;
    }

    private static void requireState(Wire wire, WireStatus... allowed) {
        for (WireStatus status : allowed) {
            if (wire.status() == status) {
                return;
            }
        }
        throw WireProblem.conflict("INVALID_TRANSITION", "This action is unavailable while the wire is " + wire.status() + ".");
    }

    private static void requireDuplicateCleared(Wire wire) {
        if (wire.duplicateBlocksProcessing()) {
            throw WireProblem.conflict("DUPLICATE_SUSPECTED", "The maker must confirm the suspected duplicate first.");
        }
    }

    private static String auditReason(String code, String reason) {
        return reason == null || reason.isBlank() ? code : code + " | " + WireValidation.required(reason, "reason", 250);
    }

    private static WireProblem idempotencyConflict() {
        return WireProblem.conflict("IDEMPOTENCY_CONFLICT", "This key already belongs to a different request.");
    }

    private String fingerprint(WireRequest payment) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(payment)));
        } catch (NoSuchAlgorithmException | JsonProcessingException exception) {
            throw new IllegalStateException("Cannot fingerprint the request.", exception);
        }
    }

    record Creation(Wire wire, boolean replayed) {}
    record Page(List<Wire> items, int page, boolean hasNext) {}
}
