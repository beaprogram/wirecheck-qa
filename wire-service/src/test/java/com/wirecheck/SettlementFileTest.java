package com.wirecheck;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Compares whole records with literal text, so a change to the layout must be deliberate. */
class SettlementFileTest {
    private static final LocalDate DATE = LocalDate.parse("2026-07-02");
    private static final Instant CREATED = Instant.parse("2026-07-03T02:00:00Z");

    @Test
    void writesTheLiteralRecords() {
        var domestic = new WireRequest(null, "Fixture Éloïse ☃", "000", "00002", "0099", null, null, new BigDecimal("1234.05"), "CAD", "Synthetic");
        var international = new WireRequest(null, "Fixture Overseas", null, null, null, "MHBXZZ00", "GB56ZZZZ00000000000000",
                new BigDecimal("1000000.00"), "USD", "Synthetic");
        assertThat(lines(List.of(settlement(domestic), settlement(international)))).containsExactly(
                "HWIRESETL2026070220260703020000" + " ".repeat(319),
                "D0000001" + "M1" + " ".repeat(33) + "E1" + " ".repeat(33) + "00000009" + "12345" + " ".repeat(29)
                        + "Fixture Eloise ?" + " ".repeat(124) + "00000002   " + "0099" + " ".repeat(30)
                        + "CAD" + "0000000123405" + "20260702" + "20260702150000" + " ".repeat(7),
                "D0000002" + "M1" + " ".repeat(33) + "E1" + " ".repeat(33) + "00000009" + "12345" + " ".repeat(29)
                        + "Fixture Overseas" + " ".repeat(124) + "MHBXZZ00   " + "GB56ZZZZ00000000000000" + " ".repeat(12)
                        + "USD" + "0000100000000" + "20260702" + "20260702150000" + " ".repeat(7),
                "T0000002" + "000000100123405" + " ".repeat(327));
    }

    @Test
    void addsLargeAmountsWithoutOverflow() {
        var largest = new WireRequest(null, "Fixture", "000", "00002", "1", null, null, WireValidation.MAX_AMOUNT, "CAD", "Synthetic");
        // 5,000 wires of 1,000,000.00 pass the limits of a 32-bit total in both cents and dollars.
        assertThat(lines(Collections.nCopies(5_000, settlement(largest))).getLast().stripTrailing())
                .isEqualTo("T0005000000500000000000");
    }

    @Test
    void refusesValuesThatDoNotFit() {
        assertThat(SettlementFile.number(999, 3)).isEqualTo("999");
        assertThatThrownBy(() -> SettlementFile.number(1000, 3)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SettlementFile.text("ABCD", 3)).isInstanceOf(IllegalStateException.class);
        // The sequence number runs out before the hash total can.
        assertThat(9_999_999L * WireValidation.MAX_AMOUNT.movePointRight(2).longValueExact()).isLessThan(1_000_000_000_000_000L);
    }

    private static List<String> lines(List<SettlementFile.Settlement> settlements) {
        String file = new String(SettlementFile.write(DATE, CREATED, settlements), StandardCharsets.US_ASCII);
        assertThat(file).endsWith("\n");
        return file.lines().toList();
    }

    private static SettlementFile.Settlement settlement(WireRequest payment) {
        Instant settled = Instant.parse("2026-07-02T15:00:00Z");
        var wire = new Wire(new UUID(0, 1), "hash", "M1", "E1", payment, DATE, WireStatus.SETTLED, null,
                false, false, "maker", null, settled, settled, 5, null);
        return new SettlementFile.Settlement(wire, "000", "00009", "12345", settled);
    }
}
