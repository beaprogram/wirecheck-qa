package com.wirecheck;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

@Component
final class WireValidation {
    static final BigDecimal DUAL_APPROVAL_LIMIT = new BigDecimal("10000.00");
    static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000.00");

    WireRequest normalize(WireRequest input) {
        if (input == null || input.debtorAccountId() == null) {
            throw WireProblem.invalid("REQUIRED_FIELD", "debtorAccountId", "Choose a debtor account.");
        }
        String name = required(input.creditorName(), "creditorName", 140);
        String purpose = required(input.purpose(), "purpose", 140);
        String currency = upper(input.currency());
        if (currency == null || !Set.of("CAD", "USD").contains(currency)) {
            throw WireProblem.invalid("UNSUPPORTED_CURRENCY", "currency", "Use CAD or USD.");
        }
        BigDecimal amount = input.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(MAX_AMOUNT) > 0) {
            throw WireProblem.invalid("INVALID_AMOUNT", "amount", "Enter a positive amount up to 1000000.00 with at most two decimals.");
        }

        String institution = clean(input.creditorInstitution());
        String transit = clean(input.creditorTransit());
        String account = upper(input.creditorAccount());
        String bic = upper(input.creditorBic());
        String iban = upper(input.creditorIban());
        iban = iban == null ? null : iban.replace(" ", "");
        if (bic == null && iban == null) {
            match(institution, "[0-9]{3}", "INVALID_INSTITUTION", "creditorInstitution", "Enter a three-digit institution number.");
            match(transit, "[0-9]{5}", "INVALID_TRANSIT", "creditorTransit", "Enter a five-digit transit number.");
            match(account, "[0-9]{1,34}", "INVALID_CREDITOR_ACCOUNT", "creditorAccount", "Enter the domestic account number.");
        } else {
            match(bic, "[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?", "INVALID_BIC", "creditorBic", "Enter a BIC with eight or eleven characters.");
            if (institution != null || transit != null || (account != null && iban != null)) {
                throw WireProblem.invalid("MIXED_ROUTING", "creditorIban", "For international wires use a BIC and exactly one IBAN or account number.");
            }
            if (iban != null && !validIban(iban)) {
                throw WireProblem.invalid("INVALID_IBAN", "creditorIban", "Enter an IBAN with valid check digits.");
            }
            if (iban == null) {
                match(account, "[A-Z0-9]{1,34}", "INVALID_CREDITOR_ACCOUNT", "creditorAccount", "Enter the international account number or an IBAN.");
            }
        }
        return new WireRequest(input.debtorAccountId(), name, institution, transit, account, bic, iban,
                amount.setScale(2), currency, purpose);
    }

    static boolean validIban(String iban) {
        if (!iban.matches("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}")) {
            return false;
        }
        String reordered = iban.substring(4) + iban.substring(0, 4);
        int remainder = 0;
        for (int index = 0; index < reordered.length(); index++) {
            char c = reordered.charAt(index);
            remainder = c >= 'A' ? (remainder * 100 + c - 'A' + 10) % 97 : (remainder * 10 + c - '0') % 97;
        }
        return remainder == 1;
    }

    static String required(String value, String field, int limit) {
        String cleaned = clean(value);
        if (cleaned == null || cleaned.length() > limit || cleaned.codePoints().anyMatch(code -> Character.isISOControl(code)
                || (code >= 0xD800 && code <= 0xDFFF) || code == 0xFFFE || code == 0xFFFF)) {
            throw WireProblem.invalid("INVALID_FIELD", field, "Provide " + field + " within " + limit + " characters.");
        }
        return cleaned;
    }

    private static void match(String value, String pattern, String code, String field, String detail) {
        if (value == null || !value.matches(pattern)) {
            throw WireProblem.invalid(code, field, detail);
        }
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String upper(String value) {
        String cleaned = clean(value);
        return cleaned == null ? null : cleaned.toUpperCase(Locale.ROOT);
    }
}
