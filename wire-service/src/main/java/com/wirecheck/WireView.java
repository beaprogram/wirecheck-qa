package com.wirecheck;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record WireView(UUID id, String messageId, String endToEndId, UUID debtorAccountId,
                       String creditorName, String creditorInstitution, String creditorTransit,
                       String creditorAccount, String creditorBic, String creditorIban, BigDecimal amount,
                       String currency, String purpose, LocalDate valueDate, WireStatus status,
                       List<String> flags, boolean duplicateConfirmed, String createdBy, String approvedBy,
                       Instant createdAt, Instant updatedAt, long version, boolean messageAvailable) {
    static WireView from(Wire wire) {
        WireRequest payment = wire.payment();
        return new WireView(wire.id(), wire.messageId(), wire.endToEndId(), payment.debtorAccountId(),
                payment.creditorName(), payment.creditorInstitution(), payment.creditorTransit(), payment.creditorAccount(),
                payment.creditorBic(), payment.creditorIban(), payment.amount(), payment.currency(), payment.purpose(),
                wire.valueDate(), wire.status(), wire.duplicateSuspected() ? List.of("DUPLICATE_SUSPECTED") : List.of(),
                wire.duplicateConfirmed(), wire.createdBy(), wire.approvedBy(), wire.createdAt(), wire.updatedAt(),
                wire.version(), wire.pacs008() != null);
    }
}
