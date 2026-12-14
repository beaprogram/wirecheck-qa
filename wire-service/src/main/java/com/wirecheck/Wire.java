package com.wirecheck;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

record Wire(UUID id, String requestHash, String messageId, String endToEndId, WireRequest payment,
            LocalDate valueDate, WireStatus status, WireStatus holdResumeStatus,
            boolean duplicateSuspected, boolean duplicateConfirmed, String createdBy, String approvedBy,
            Instant createdAt, Instant updatedAt, long version, String pacs008) {
    boolean needsChecker() {
        return payment.amount().compareTo(WireValidation.DUAL_APPROVAL_LIMIT) > 0;
    }

    boolean duplicateBlocksProcessing() {
        return duplicateSuspected && !duplicateConfirmed;
    }
}
