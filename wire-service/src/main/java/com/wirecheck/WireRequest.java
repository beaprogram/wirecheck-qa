package com.wirecheck;

import java.math.BigDecimal;
import java.util.UUID;

public record WireRequest(UUID debtorAccountId, String creditorName, String creditorInstitution,
                          String creditorTransit, String creditorAccount, String creditorBic,
                          String creditorIban, BigDecimal amount, String currency, String purpose) {
    String destinationKey() {
        if (creditorBic == null) {
            return "domestic:" + creditorInstitution + ":" + creditorTransit + ":" + creditorAccount;
        }
        // BIC8 and the corresponding primary-office BIC11 identify the same destination.
        String bic = creditorBic.length() == 8 ? creditorBic + "XXX" : creditorBic;
        return "international:" + bic + ":" + (creditorIban == null ? creditorAccount : creditorIban);
    }
}
