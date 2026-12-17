package com.wirecheck;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Writes the fixed-width settlement file described by copybook/WIRESETL.cpy. The tests read the positions
 * from the copybook, so a wrong width here cannot cancel itself out.
 */
final class SettlementFile {
    private static final String FILE_ID = "WIRESETL";
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withZone(ZoneOffset.UTC);

    private SettlementFile() {}

    static byte[] write(LocalDate businessDate, Instant createdAt, List<Settlement> settlements) {
        var file = new StringBuilder();
        file.append('H').append(text(FILE_ID, 8)).append(DATE.format(businessDate)).append(TIMESTAMP.format(createdAt))
                .append(text("", 319)).append('\n');
        long hashTotal = 0;
        for (int index = 0; index < settlements.size(); index++) {
            Settlement settlement = settlements.get(index);
            Wire wire = settlement.wire();
            WireRequest payment = wire.payment();
            boolean domestic = payment.creditorBic() == null;
            long cents = cents(payment.amount());
            hashTotal = Math.addExact(hashTotal, cents);
            file.append('D').append(number(index + 1L, 7))
                    .append(text(wire.messageId(), 35)).append(text(wire.endToEndId(), 35))
                    .append(text(settlement.debtorInstitution(), 3)).append(text(settlement.debtorTransit(), 5))
                    .append(text(settlement.debtorAccount(), 34)).append(text(payment.creditorName(), 140))
                    .append(text(domestic ? payment.creditorInstitution() + payment.creditorTransit() : payment.creditorBic(), 11))
                    .append(text(payment.creditorIban() == null ? payment.creditorAccount() : payment.creditorIban(), 34))
                    .append(text(payment.currency(), 3)).append(number(cents, 13))
                    .append(DATE.format(wire.valueDate())).append(TIMESTAMP.format(settlement.settledAt()))
                    .append(text("", 7)).append('\n');
        }
        file.append('T').append(number(settlements.size(), 7)).append(number(hashTotal, 15)).append(text("", 327)).append('\n');
        return file.toString().getBytes(StandardCharsets.US_ASCII);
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

    record Settlement(Wire wire, String debtorInstitution, String debtorTransit, String debtorAccount, Instant settledAt) {}
}
