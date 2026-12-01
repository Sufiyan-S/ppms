package com.ppms.shift;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class MeterRolloverTest {

    private static final BigDecimal MAX = new BigDecimal("99999999.999");

    @Test
    void aRolloverNeedsTheStartNearTheTopAndTheEndNearZero() {
        assertThat(MeterRollover.canRollOver(new BigDecimal("99999900.000"), new BigDecimal("50.000"), MAX)).isTrue();
        assertThat(MeterRollover.canRollOver(new BigDecimal("99000000.000"), new BigDecimal("0.000"), MAX)).isTrue();
    }

    @Test
    void anEndReadingAboveOnePercentOfTheMeterIsAMistypedReadingNotARollover() {
        assertThat(MeterRollover.canRollOver(new BigDecimal("99999900.000"), new BigDecimal("98000000.000"), MAX)).isFalse();
        assertThat(MeterRollover.canRollOver(new BigDecimal("99999900.000"), new BigDecimal("1000000.000"), MAX)).isFalse();
    }

    @Test
    void aStartReadingBelowNinetyNinePercentOfTheMeterCannotRollOver() {
        assertThat(MeterRollover.canRollOver(new BigDecimal("98999999.999"), new BigDecimal("10.000"), MAX)).isFalse();
    }

    @Test
    void theStepFromTheMaximumBackToZeroCountsAsOneMeterUnit() {
        assertThat(MeterRollover.unitsBetween(MAX, new BigDecimal("0.000"), MAX)).isEqualByComparingTo("0.001");
        assertThat(MeterRollover.unitsBetween(new BigDecimal("99999990.000"), new BigDecimal("10.000"), MAX))
                .isEqualByComparingTo("20.000");
    }

    @Test
    void readingsGoingUpGiveTheirDifference() {
        assertThat(MeterRollover.unitsBetween(new BigDecimal("1000.000"), new BigDecimal("1012.345"), MAX))
                .isEqualByComparingTo("12.345");
    }
}
