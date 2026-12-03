package com.ppms.adjustment;

import java.math.BigDecimal;

/**
 * The dip check taken with a meter adjustment, as the approval queue and the adjustment history show it.
 *
 * @param expectedStock what the tank should have held: book stock less fuel sold on shifts still open
 * @param variance      measuredQuantity less expectedStock; negative is a shortage
 * @param status        WITHIN_TOLERANCE, PENDING_REVIEW or REVIEWED
 */
public record AdjustmentDipCheck(
        Long id,
        String tankIdentifier,
        BigDecimal measuredQuantity,
        BigDecimal expectedStock,
        BigDecimal variance,
        BigDecimal dipTolerance,
        String status
) {}
