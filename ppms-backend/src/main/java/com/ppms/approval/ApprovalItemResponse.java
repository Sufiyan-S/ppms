package com.ppms.approval;

import com.ppms.adjustment.AdjustmentDipCheck;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;

/**
 * One expense, credit payment or meter adjustment waiting for an Owner or Admin.
 *
 * @param amount          null for a meter adjustment, which has no money value
 * @param category        expense category, or fuel type of a meter adjustment; null for a credit payment
 * @param clientId        credit client paying; null for an expense
 * @param blockedReason   why the current user cannot decide this item; null when they can
 * @param blockedReasonCode names blockedReason for translated screens, filled with blockedReasonParams
 * @param litres          litres a meter adjustment's old meter dispensed after the last shift closed; null for other items
 * @param nozzleLabel     DU and nozzle of a meter adjustment, e.g. "DU 1 · Nozzle 2"; null for other items
 * @param adjustmentType  RESET or METER_REPLACED for a meter adjustment; null for other items
 * @param previousReading the nozzle's last reading when a meter adjustment was asked for; null for other items
 * @param oldMeterFinalReading the old meter's last number; null for other items
 * @param newReading      the reading the next shift starts from; null for other items
 * @param newMeterMaxValue a replaced meter's new maximum, when given; null otherwise
 * @param dipCheck        dip check taken with a meter adjustment; null for other items and older adjustments
 */
public record ApprovalItemResponse(
        ApprovalKind kind,
        Long id,
        BigDecimal amount,
        LocalDate itemDate,
        String submittedByName,
        OffsetDateTime submittedAt,
        String category,
        Long clientId,
        String clientName,
        String note,
        String blockedReason,
        String blockedReasonCode,
        Map<String, Object> blockedReasonParams,
        BigDecimal litres,
        String nozzleLabel,
        String adjustmentType,
        BigDecimal previousReading,
        BigDecimal oldMeterFinalReading,
        BigDecimal newReading,
        BigDecimal newMeterMaxValue,
        AdjustmentDipCheck dipCheck
) {}
