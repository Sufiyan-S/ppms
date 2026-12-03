package com.ppms.adjustment;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** A meter adjustment with the dip check taken with it; dipCheck is null on adjustments recorded before V66. */
public record ReadingAdjustmentResponse(
        @JsonUnwrapped NozzleReadingAdjustment adjustment,
        AdjustmentDipCheck dipCheck
) {}
