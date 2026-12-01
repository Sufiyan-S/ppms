package com.ppms.credit;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class DailyPrincipalTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 1);

    @Test
    void principalOnADayIsEveryChangeDatedOnOrBeforeIt() {
        DailyPrincipal principal = new DailyPrincipal(Map.of(
                START.plusDays(2), new BigDecimal("1000.00"),
                START.plusDays(5), new BigDecimal("-400.00"),
                START.plusDays(9), new BigDecimal("250.50")));

        assertThat(principal.on(START)).isEqualByComparingTo("0");
        assertThat(principal.on(START.plusDays(2))).isEqualByComparingTo("1000.00");
        assertThat(principal.on(START.plusDays(7))).isEqualByComparingTo("600.00");
        assertThat(principal.on(START.plusDays(30))).isEqualByComparingTo("850.50");
    }

    @Test
    void runningTotalsGiveExactlyWhatAddingUpEveryChangeGivesOnRandomLedgers() {
        Random random = new Random(20261130L);
        for (int ledger = 0; ledger < 200; ledger++) {
            Map<LocalDate, BigDecimal> changes = new HashMap<>();
            int changeCount = random.nextInt(40);
            for (int i = 0; i < changeCount; i++) {
                LocalDate day = START.plusDays(random.nextInt(120));
                BigDecimal amount = BigDecimal.valueOf(random.nextLong(-500_000, 500_000), random.nextInt(3));
                changes.merge(day, amount, BigDecimal::add);
            }
            DailyPrincipal principal = new DailyPrincipal(changes);
            for (LocalDate day = START.minusDays(3); day.isBefore(START.plusDays(125)); day = day.plusDays(1)) {
                assertThat(principal.on(day)).isEqualTo(sumOfChangesUpTo(changes, day));
            }
        }
    }

    /** The way the principal was worked out before the running totals: a pass over every change for each day. */
    private static BigDecimal sumOfChangesUpTo(Map<LocalDate, BigDecimal> changes, LocalDate day) {
        return changes.entrySet().stream()
                .filter(change -> !change.getKey().isAfter(day))
                .map(Map.Entry::getValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
