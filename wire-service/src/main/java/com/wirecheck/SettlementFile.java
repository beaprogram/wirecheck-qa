package com.wirecheck;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

/**
 * Writes the fixed-width settlement file described by copybook/WIRESETL.cpy. The tests read the positions
 * from the copybook, so a wrong width here cannot cancel itself out.
 */
final class SettlementFile {
    private static final String FILE_ID = "WIRESETL";
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withZone(ZoneOffset.UTC);

    private SettlementFile() {}

    static byte[] write(LocalDate businessDate, Instant createdAt, List<Movement> settlements, List<Movement> returns,
                        Function<Instant, LocalDate> businessDateOf) {
        var file = new StringBuilder();
        file.append('H').append(text(FILE_ID, 8)).append(DATE.format(businessDate)).append(TIMESTAMP.format(createdAt))
                .append(text("", 369)).append('\n');
        long hashTotal = 0;
        long sequence = 0;
        for (Movement settlement : settlements) {
            Wire wire = settlement.wire();
            WireRequest payment = wire.payment();
            boolean domestic = payment.creditorBic() == null;
            long cents = cents(payment.amount());
            hashTotal = Math.addExact(hashTotal, cents);
            file.append('D').append(number(++sequence, 7))
                    .append(text(wire.messageId(), 35)).append(text(wire.endToEndId(), 35))
                    .append(text(wire.uetr(), 36))
                    .append(text(settlement.debtorInstitution(), 3)).append(text(settlement.debtorTransit(), 5))
                    .append(text(settlement.debtorAccount(), 34)).append(text(payment.creditorName(), 140))
                    .append(text(domestic ? payment.creditorInstitution() + payment.creditorTransit() : payment.creditorBic(), 11))
                    .append(text(payment.creditorIban() == null ? payment.creditorAccount() : payment.creditorIban(), 34))
                    .append(text(payment.currency(), 3)).append(number(cents, 13))
                    .append(DATE.format(wire.valueDate())).append(TIMESTAMP.format(settlement.at()))
                    .append(text("", 21)).append('\n');
        }
        for (Movement returned : returns) {
            Wire wire = returned.wire();
            long cents = cents(wire.payment().amount());
            hashTotal = Math.addExact(hashTotal, cents);
            file.append('R').append(number(++sequence, 7))
                    .append(text(wire.endToEndId(), 35)).append(text(wire.uetr(), 36))
                    .append(DATE.format(wire.valueDate())).append(DATE.format(businessDateOf.apply(returned.settledAt())))
                    .append(text(returned.debtorInstitution(), 3)).append(text(returned.debtorTransit(), 5))
                    .append(text(returned.debtorAccount(), 34)).append(text(wire.payment().currency(), 3))
                    .append(number(cents, 13)).append(text(reasonCode(returned.auditReason()), 35))
                    .append(TIMESTAMP.format(returned.at())).append(text("", 198)).append('\n');
        }
        file.append('T').append(number(settlements.size(), 7)).append(number(returns.size(), 7))
                .append(number(hashTotal, 15)).append(text("", 370)).append('\n');
        return file.toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** The audit entry holds the event code and then the reason from the return message. */
    private static String reasonCode(String auditReason) {
        return auditReason.substring(auditReason.indexOf(" | ") + 3);
    }

    private static long cents(BigDecimal amount) {
        return amount.movePointRight(2).longValueExact();
    }

    /** Refuses a value that does not fit. A shortened total would hide missing money. */
    static String number(long value, int width) {
        String digits = Long.toString(value);
        if (value < 0 || digits.length() > width) {
            throw new IllegalStateException("The value " + value + " does not fit in " + width + " digits.");
        }
        return "0".repeat(width - digits.length()) + digits;
    }

    /** Removes accents and replaces other non-ASCII characters, so that one character is always one byte. */
    static String text(String value, int width) {
        String ascii = Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^ -~]", "?");
        if (ascii.length() > width) {
            throw new IllegalStateException("The text does not fit in " + width + " characters.");
        }
        return ascii + " ".repeat(width - ascii.length());
    }

    /** One settlement or one return, with the time and reason of its audit event and the time the wire settled. */
    record Movement(Wire wire, String debtorInstitution, String debtorTransit, String debtorAccount, Instant at,
                    String auditReason, Instant settledAt) {}
}
