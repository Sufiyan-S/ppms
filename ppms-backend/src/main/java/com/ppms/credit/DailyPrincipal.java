package com.ppms.credit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * The principal interest is charged on, day by day: the running total of every change dated on or before the day.
 * The running totals are added up once, so reading a day is a lookup instead of a pass over every change.
 */
final class DailyPrincipal {

    private final NavigableMap<LocalDate, BigDecimal> totalByDay = new TreeMap<>();

    DailyPrincipal(Map<LocalDate, BigDecimal> changesByDay) {
        BigDecimal runningTotal = BigDecimal.ZERO;
        for (Map.Entry<LocalDate, BigDecimal> change : new TreeMap<>(changesByDay).entrySet()) {
            runningTotal = runningTotal.add(change.getValue());
            totalByDay.put(change.getKey(), runningTotal);
        }
    }

    BigDecimal on(LocalDate day) {
        Map.Entry<LocalDate, BigDecimal> latest = totalByDay.floorEntry(day);
        return latest != null ? latest.getValue() : BigDecimal.ZERO;
    }
}
