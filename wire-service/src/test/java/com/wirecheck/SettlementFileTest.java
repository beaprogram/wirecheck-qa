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
    private static final String UETR = "00000000-0000-4000-8000-000000000001";
    private static final LocalDate DATE = LocalDate.parse("2026-07-02");
    private static final Instant CREATED = Instant.parse("2026-07-03T02:00:00Z");

    @Test
    void writesTheLiteralRecords() {
        var domestic = new WireRequest(null, "Fixture Éloïse ☃", "000", "00002", "0099", null, null, new BigDecimal("1234.05"), "CAD", "Synthetic");
        var international = new WireRequest(null, "Fixture Overseas", null, null, null, "MHBXZZ00", "GB56ZZZZ00000000000000",
                new BigDecimal("1000000.00"), "USD", "Synthetic");
        assertThat(lines(List.of(movement(domestic), movement(international)), List.of(returned(domestic, "AC04 | Compte fermé"))))
                .containsExactly(
                "HWIRESETL2026070220260703020000" + " ".repeat(369),
                "D0000001" + "M1" + " ".repeat(33) + "E1" + " ".repeat(33) + UETR + "00000009" + "12345" + " ".repeat(29)
                        + "Fixture Eloise ?" + " ".repeat(124) + "00000002   " + "0099" + " ".repeat(30)
                        + "CAD" + "0000000123405" + "20260702" + "20260702150000" + " ".repeat(21),
                "D0000002" + "M1" + " ".repeat(33) + "E1" + " ".repeat(33) + UETR + "00000009" + "12345" + " ".repeat(29)
                        + "Fixture Overseas" + " ".repeat(124) + "MHBXZZ00   " + "GB56ZZZZ00000000000000" + " ".repeat(12)
                        + "USD" + "0000100000000" + "20260702" + "20260702150000" + " ".repeat(21),
                "R0000003" + "E1" + " ".repeat(33) + UETR + "20260702" + "20260630" + "00000009" + "12345" + " ".repeat(29)
                        + "CAD" + "0000000123405" + "AC04 | Compte ferme" + " ".repeat(16) + "20260702150000" + " ".repeat(198),
                "T0000002" + "0000001" + "000000100246810" + " ".repeat(370));
    }

    @Test
    void addsLargeAmountsWithoutOverflow() {
        var largest = new WireRequest(null, "Fixture", "000", "00002", "1", null, null, WireValidation.MAX_AMOUNT, "CAD", "Synthetic");
        // 5,000 records of 1,000,000.00 pass the limits of a 32-bit total in both cents and dollars.
        assertThat(lines(Collections.nCopies(4_000, movement(largest)), Collections.nCopies(1_000, returned(largest, "FIXTURE"))).getLast().stripTrailing())
                .isEqualTo("T00040000001000000500000000000");
    }

    @Test
    void refusesValuesThatDoNotFit() {
        assertThat(SettlementFile.number(999, 3)).isEqualTo("999");
        assertThatThrownBy(() -> SettlementFile.number(1000, 3)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SettlementFile.text("ABCD", 3)).isInstanceOf(IllegalStateException.class);
        // The sequence number runs out before the hash total can.
        assertThat(9_999_999L * WireValidation.MAX_AMOUNT.movePointRight(2).longValueExact()).isLessThan(1_000_000_000_000_000L);
    }

    private static List<String> lines(List<SettlementFile.Movement> settlements, List<SettlementFile.Movement> returns) {
        String file = new String(SettlementFile.write(DATE, CREATED, settlements, returns,
                settled -> LocalDate.parse("2026-06-30")), StandardCharsets.US_ASCII);
        assertThat(file).endsWith("\n");
        return file.lines().toList();
    }

    private static SettlementFile.Movement returned(WireRequest payment, String reason) {
        var original = movement(payment);
        return new SettlementFile.Movement(original.wire(), "000", "00009", "12345", original.at(), "PACS004_RETURNED | " + reason, original.at());
    }

    private static SettlementFile.Movement movement(WireRequest payment) {
        Instant settled = Instant.parse("2026-07-02T15:00:00Z");
        var wire = new Wire(UUID.fromString(UETR), "hash", "M1", "E1", payment, DATE, WireStatus.SETTLED, null,
                false, false, "maker", null, settled, settled, 5, null);
        return new SettlementFile.Movement(wire, "000", "00009", "12345", settled, "PACS002_SETTLED", settled);
    }
}
