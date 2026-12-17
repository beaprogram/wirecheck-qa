package com.wirecheck;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

record Wire(UUID id, String requestHash, String messageId, String endToEndId, WireRequest payment,
            LocalDate valueDate, WireStatus status, WireStatus holdResumeStatus,
            boolean duplicateSuspected, boolean duplicateConfirmed, String createdBy, String approvedBy,
            Instant createdAt, Instant updatedAt, long version, String pacs008) {
    /** The unique end-to-end transaction reference. The wire ID is already a random version 4 UUID, as a UETR must be. */
    String uetr() {
        return id.toString();
    }

    boolean needsChecker() {
        return payment.amount().compareTo(WireValidation.DUAL_APPROVAL_LIMIT) > 0;
    }

    boolean duplicateBlocksProcessing() {
        return duplicateSuspected && !duplicateConfirmed;
    }
}
