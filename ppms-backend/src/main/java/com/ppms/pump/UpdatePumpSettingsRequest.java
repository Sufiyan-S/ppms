package com.ppms.pump;

import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalTime;

/** A missing value is left unchanged; an empty GST text value clears it. */
public record UpdatePumpSettingsRequest(
        BigDecimal discrepancyEscalationThreshold,
        BigDecimal expenseApprovalThreshold,
        String gstin,
        @Size(max = 150, message = "Legal name must be at most 150 characters") String legalName,
        @Size(max = 60, message = "State name must be at most 60 characters") String stateName,
        String invoicePrefix,
        BigDecimal receiptTolerancePercent,
        BigDecimal densityTolerance,
        BigDecimal safeCountTolerance,
        LocalTime safeCountCutoffTime,
        Integer earlyStartGraceMinutes,
        BigDecimal roundingTolerance,
        BigDecimal testVolumeLitres,
        BigDecimal maxTestLitresPerNozzle,
        Boolean blindCashCount,
        BigDecimal shiftDiscrepancyAlertThreshold
) {}
