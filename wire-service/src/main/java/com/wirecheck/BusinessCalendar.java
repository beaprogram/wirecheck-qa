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
        return isBusinessDay(date) ? date : nextBusinessDay(date);
    }

    /** The latest business day whose cutoff has passed. Nothing can be added to it. */
    LocalDate lastClosedDate(Instant now) {
        return previousBusinessDay(valueDate(now));
    }

    Instant cutoff(LocalDate date) {
        return date.atTime(CUTOFF).atZone(HALIFAX).toInstant();
    }

    boolean isBusinessDay(LocalDate date) {
        return date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY && !store.isHoliday(date);
    }

    LocalDate nextBusinessDay(LocalDate date) {
        do {
            date = date.plusDays(1);
        } while (!isBusinessDay(date));
        return date;
    }

    LocalDate previousBusinessDay(LocalDate date) {
        do {
            date = date.minusDays(1);
        } while (!isBusinessDay(date));
        return date;
    }
}
