package com.wirecheck;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DomainRulesTest {
    static final UUID CAD_ACCOUNT = UUID.fromString("00000000-0000-4000-8000-000000000101");
    private final WireValidation validation = new WireValidation();

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01", "1.001", "1000000.01"})
    void rejectsInvalidAmounts(String value) {
        problem("INVALID_AMOUNT", () -> validation.normalize(domestic(new BigDecimal(value), "CAD", "000", "00001")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "10000.00", "10000.01", "1000000.00"})
    void acceptsAmountBoundaries(String value) {
        assertThat(validation.normalize(domestic(new BigDecimal(value), "CAD", "000", "00001")).amount())
                .isEqualByComparingTo(value);
    }

    @Test
    void validatesRequiredFieldsCurrenciesAndDomesticRouting() {
        problem("REQUIRED_FIELD", () -> validation.normalize(null));
        problem("UNSUPPORTED_CURRENCY", () -> validation.normalize(domestic(BigDecimal.ONE, "EUR", "000", "00001")));
        problem("INVALID_INSTITUTION", () -> validation.normalize(domestic(BigDecimal.ONE, "CAD", "00", "00001")));
        problem("INVALID_TRANSIT", () -> validation.normalize(domestic(BigDecimal.ONE, "CAD", "000", "0001")));
        WireRequest normalized = validation.normalize(domestic(new BigDecimal("9"), "cad", "000", "00001"));
        assertThat(normalized.creditorTransit()).isEqualTo("00001");
        assertThat(normalized.currency()).isEqualTo("CAD");
        assertThat(normalized.amount()).isEqualTo(new BigDecimal("9.00"));
    }

    @Test
    void validatesInternationalBicIbanAndAccountChoice() {
        WireRequest original = international("MHBXZZ00", "GB56ZZZZ00000000000000", null);
        WireRequest longer = international("MHBXZZ00XXX", "GB56ZZZZ00000000000000", null);
        assertThat(validation.normalize(original).destinationKey())
                .isEqualTo(validation.normalize(longer).destinationKey());
        assertThat(WireValidation.validIban("GB56ZZZZ00000000000000")).isTrue();
        problem("INVALID_IBAN", () -> validation.normalize(international("MHBXZZ00", "GB56ZZZZ00000000000001", null)));
        problem("INVALID_BIC", () -> validation.normalize(international("BADBIC", "GB56ZZZZ00000000000000", null)));
        problem("MIXED_ROUTING", () -> validation.normalize(international("MHBXZZ00", "GB56ZZZZ00000000000000", "00000002")));
        assertThat(validation.normalize(international("MHBXZZ00XXX", null, "00000002")).creditorAccount())
                .isEqualTo("00000002");
    }

    @Test
    void rejectsTextThatCannotBeRepresentedInAnXmlMessage() {
        problem("INVALID_FIELD", () -> WireValidation.required("Fixture\uFFFF", "creditorName", 140));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-07-02T18:59:59Z,2026-07-02",
            "2026-07-02T19:00:00Z,2026-07-03",
            "2026-07-01T10:00:00Z,2026-07-02",
            "2026-07-03T19:01:00Z,2026-07-06",
            "2026-07-04T10:00:00Z,2026-07-06",
            "2026-12-24T20:00:00Z,2026-12-29",
            "2026-12-15T19:59:59Z,2026-12-15",
            "2026-12-15T20:00:00Z,2026-12-16"
    })
    void usesHalifaxCutoffWeekendsAndSeededHolidayRules(String timestamp, String expected) {
        WireStore store = mock(WireStore.class);
        when(store.isHoliday(LocalDate.parse("2026-07-01"))).thenReturn(true);
        when(store.isHoliday(LocalDate.parse("2026-12-25"))).thenReturn(true);
        when(store.isHoliday(LocalDate.parse("2026-12-28"))).thenReturn(true);
        assertThat(new BusinessCalendar(store).valueDate(Instant.parse(timestamp))).isEqualTo(LocalDate.parse(expected));
    }

    @Test
    void checksSyntheticWatchlistCaseAndSearchesTheDuplicateWindow() {
        WireStore store = mock(WireStore.class);
        var screening = new Screening(store);
        var payment = domestic(BigDecimal.ONE, "CAD", "000", "00001");
        Instant now = Instant.parse("2026-11-17T15:00:00Z");
        when(store.isWatchlisted("fixture screening match")).thenReturn(true);
        when(store.hasDuplicate(payment, now.minus(Duration.ofHours(24)), now)).thenReturn(true);
        assertThat(screening.watchlistHit(" fIXture SCREENING match ")).isTrue();
        assertThat(screening.watchlistHit("fixture screening matched")).isFalse();
        assertThat(screening.potentialDuplicate(payment, now)).isTrue();
        verify(store).hasDuplicate(payment, now.minus(Duration.ofHours(24)), now);
    }

    /** ET-01 found that these spellings of a watchlist name were released without a hold (WC-D-006). */
    @ParameterizedTest
    @ValueSource(strings = {"Fixture  Screening Match", "Fixture Screening Match.", "Fixture Scr\u00e9ening Match",
            "Fixture Screening\u2010Match", "\uff26ixture Screening Match", "Fixture Screen\u200bing Match",
            "Fixture \u202eScreening\u202c Match", "FIXTURE-SCREENING-MATCH"})
    void matchesWatchlistNamesWhateverTheirSpacingAccentsOrCharacterForms(String name) {
        WireStore store = mock(WireStore.class);
        when(store.isWatchlisted("fixture screening match")).thenReturn(true);
        assertThat(new Screening(store).watchlistHit(name)).isTrue();
    }

    @Test
    void keepsTheLettersAndDigitsOfANameWhenNormalizing() {
        assertThat(Screening.normalize(" O'Brien \u00c5ngstr\u00f6m Ltd. 42 ")).isEqualTo("o brien angstrom ltd 42");
        assertThat(Screening.normalize("Fixture Screening Match Ltd")).isEqualTo("fixture screening match ltd");
    }

    @Test
    void checksFrozenStatusCurrencyAndAvailableFunds() {
        Account active = new Account(CAD_ACCOUNT, "000", "00001", "00000001", "MHB Fixture", "CAD",
                new BigDecimal("25.00"), BigDecimal.ZERO, "ACTIVE");
        Account frozen = new Account(CAD_ACCOUNT, "000", "00001", "00000001", "MHB Fixture", "CAD",
                new BigDecimal("25.00"), BigDecimal.ZERO, "FROZEN");
        active.requireAvailableFor(domestic(new BigDecimal("25.00"), "CAD", "000", "00001"));
        problem("INSUFFICIENT_FUNDS", () -> active.requireAvailableFor(domestic(new BigDecimal("25.01"), "CAD", "000", "00001")));
        problem("ACCOUNT_FROZEN", () -> frozen.requireAvailableFor(domestic(BigDecimal.ONE, "CAD", "000", "00001")));
        problem("ACCOUNT_CURRENCY_MISMATCH", () -> active.requireAvailableFor(domestic(BigDecimal.ONE, "USD", "000", "00001")));
    }

    @ParameterizedTest
    @CsvSource({"RECEIVED,VALIDATED", "VALIDATED,PENDING_APPROVAL", "VALIDATED,APPROVED", "VALIDATED,REJECTED",
            "PENDING_APPROVAL,APPROVED", "PENDING_APPROVAL,REJECTED", "APPROVED,RELEASED",
            "RECEIVED,ON_HOLD", "VALIDATED,ON_HOLD", "PENDING_APPROVAL,ON_HOLD", "APPROVED,ON_HOLD",
            "ON_HOLD,VALIDATED", "ON_HOLD,REJECTED", "RELEASED,SETTLED", "RELEASED,REJECTED", "SETTLED,RETURNED"})
    void allowsDocumentedTransitions(WireStatus from, WireStatus to) {
        from.requireTransitionTo(to);
    }

    @ParameterizedTest
    @CsvSource({"RECEIVED,RELEASED", "VALIDATED,SETTLED", "PENDING_APPROVAL,RELEASED", "ON_HOLD,RELEASED",
            "APPROVED,RETURNED", "RELEASED,ON_HOLD", "SETTLED,SETTLED", "RETURNED,RELEASED", "REJECTED,APPROVED"})
    void rejectsInvalidTransitions(WireStatus from, WireStatus to) {
        problem("INVALID_TRANSITION", () -> from.requireTransitionTo(to));
    }

    static void problem(String code, Runnable action) {
        assertThatExceptionOfType(WireProblem.class).isThrownBy(action::run)
                .satisfies(exception -> assertThat(exception.code()).isEqualTo(code));
    }

    private static WireRequest domestic(BigDecimal amount, String currency, String institution, String transit) {
        return new WireRequest(CAD_ACCOUNT, "Fixture Creditor", institution, transit, "00000002",
                null, null, amount, currency, "Fixture payment");
    }

    private static WireRequest international(String bic, String iban, String account) {
        return new WireRequest(CAD_ACCOUNT, "Fixture Creditor", null, null, account,
                bic, iban, BigDecimal.ONE, "CAD", "Fixture payment");
    }
}
