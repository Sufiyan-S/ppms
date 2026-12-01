package com.ppms.shift;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Units dispensed between two readings of a nozzle meter that wraps to zero at its maximum value. Readings are kept to
 * 3 decimals and the maximum is the last value the meter shows, so the step from the maximum back to 0.000 is one
 * meter unit (0.001).
 */
public final class MeterRollover {

    private static final BigDecimal ROLLOVER_START_FRACTION = new BigDecimal("0.99");
    private static final BigDecimal ROLLOVER_END_FRACTION = new BigDecimal("0.01");
    private static final BigDecimal ONE_METER_UNIT = new BigDecimal("0.001");

    private MeterRollover() {
    }

    /**
     * A meter only rolls over from the top of its range to just above zero; a lower end reading from anywhere else is
     * a mistyped reading.
     */
    public static boolean canRollOver(BigDecimal startReading, BigDecimal endReading, BigDecimal maxMeterValue) {
        return startReading.compareTo(maxMeterValue.multiply(ROLLOVER_START_FRACTION)) >= 0
                && endReading.compareTo(maxMeterValue.multiply(ROLLOVER_END_FRACTION)) < 0;
    }

    public static BigDecimal unitsBetween(BigDecimal start, BigDecimal end, BigDecimal maxMeterValue) {
        if (end.compareTo(start) >= 0) {
            return end.subtract(start).setScale(3, RoundingMode.HALF_UP);
        }
        return maxMeterValue.subtract(start).add(end).add(ONE_METER_UNIT).setScale(3, RoundingMode.HALF_UP);
    }
}
