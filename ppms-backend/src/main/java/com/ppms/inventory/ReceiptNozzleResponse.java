package com.ppms.inventory;

import java.math.BigDecimal;

/**
 * A nozzle whose meter readings a delivery receipt check on its tank needs. openShiftStartReading is where its open
 * shift started, the lowest "before" reading allowed; null when it is on no open shift and reads lastReading throughout.
 */
public record ReceiptNozzleResponse(
        Long nozzleId,
        Integer nozzleNumber,
        String duName,
        Long tankId,
        String fuelType,
        BigDecimal lastReading,
        BigDecimal maxMeterValue,
        BigDecimal openShiftStartReading
) {}
