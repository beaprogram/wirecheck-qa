package com.wirecheck;

import java.math.BigDecimal;
import java.util.UUID;

public record Account(UUID id, String institution, String transit, String accountNumber, String holderName,
                      String currency, BigDecimal availableBalance, BigDecimal reservedBalance, String status) {
    void requireAvailableFor(WireRequest payment) {
        if (!status.equals("ACTIVE")) {
            throw WireProblem.conflict("ACCOUNT_FROZEN", "The debtor account is frozen.");
        }
        if (!currency.equals(payment.currency())) {
            throw WireProblem.conflict("ACCOUNT_CURRENCY_MISMATCH", "Choose an account in the wire currency.");
        }
        if (availableBalance.compareTo(payment.amount()) < 0) {
            throw WireProblem.conflict("INSUFFICIENT_FUNDS", "The debtor account has insufficient available funds.");
        }
    }
}
