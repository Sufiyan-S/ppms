package com.ppms.shift;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Where the nozzle's shift before a backfill closed and where the one after it opened; null when there is none. */
public record BackfillNeighbourReadingsResponse(
        BigDecimal previousClosingReading,
        LocalDate previousShiftDate,
        BigDecimal nextOpeningReading,
        LocalDate nextShiftDate
) {}
