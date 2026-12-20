package com.airportshuttle;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;

final class ReportDates {
    static final ZoneId ZONE = ZoneId.of("Africa/Bamako");
    static Timestamp start(LocalDate date) {
        return Timestamp.from(date.atStartOfDay(ZONE).toInstant());
    }
    static Timestamp after(LocalDate date) {
        return start(date.plusDays(1));
    }
    private ReportDates() {}
}
