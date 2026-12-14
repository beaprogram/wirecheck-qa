package com.wirecheck;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import org.springframework.stereotype.Component;

@Component
final class BusinessCalendar {
    private static final ZoneId HALIFAX = ZoneId.of("America/Halifax");
    private static final LocalTime CUTOFF = LocalTime.of(16, 0);
    private final WireStore store;

    BusinessCalendar(WireStore store) {
        this.store = store;
    }

    LocalDate valueDate(Instant received) {
        var local = received.atZone(HALIFAX);
        LocalDate date = local.toLocalDate();
        if (!local.toLocalTime().isBefore(CUTOFF)) {
            date = date.plusDays(1);
        }
        while (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY
                || store.isHoliday(date)) {
            date = date.plusDays(1);
        }
        return date;
    }
}
