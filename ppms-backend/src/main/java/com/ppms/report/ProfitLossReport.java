package com.ppms.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record ProfitLossReport(
        Long pumpId,
        LocalDate from,
        LocalDate to,
        int totalShifts,
        /** Auto-closed shifts in the range, left out until their closing readings are entered. */
        long autoClosedShiftCount,
        BigDecimal totalRevenue,
        BigDecimal totalCogs,
        /** Fuel revenue less fuel cost of goods. */
        BigDecimal grossProfit,
        /** Counter product sales of the period, by sale date. */
        BigDecimal productRevenue,
        BigDecimal productCost,
        BigDecimal productGrossProfit,
        /** Drains and dip check variances of the period valued at purchase cost: negative is a loss. */
        BigDecimal dipNetAmount,
        BigDecimal totalCashRevenue,
        BigDecimal totalUpiRevenue,
        BigDecimal totalCardRevenue,
        BigDecimal totalCreditRevenue,
        BigDecimal totalFleetCardRevenue,
        /** Cash + UPI + card + fleet card + credit of the closed shifts. */
        BigDecimal totalCollected,
        /** Expenses dated in the period and approved. */
        BigDecimal approvedExpenses,
        /** MDR and GST on MDR of settlements that reached the bank in the period. */
        BigDecimal bankCharges,
        /** Net pay of the payroll paid in the period, by its paid date. */
        BigDecimal payrollPaid,
        /** Bad debt written off on credit accounts in the period, by its write-off date. */
        BigDecimal badDebtWrittenOff,
        /** Chargebacks and refunds the bank took in the period, by their date. */
        BigDecimal chargebacks,
        /**
         * grossProfit + productGrossProfit + dipNetAmount − approvedExpenses − payrollPaid − bankCharges − chargebacks
         * − badDebtWrittenOff, by {@link NetProfit}; the month close stores this same figure.
         */
        BigDecimal netOperatingProfit,
        List<FuelLine> byFuelType,
        List<DayLine> byDay) {

    public record FuelLine(
            String fuelType,
            BigDecimal revenue,
            BigDecimal cogs,
            BigDecimal grossProfit,
            BigDecimal grossMarginPerLitre,    // null when totalUnitsSold == 0
            List<LotCostLine> lotCostLines) {}

    /** One business day that had a closed shift: revenue and cost of goods of that day's shifts. */
    public record DayLine(
            LocalDate date,
            BigDecimal revenue,
            BigDecimal cogs,
            BigDecimal grossProfit) {}

    public record LotCostLine(
            Long lotId,
            String tankerReference,
            LocalDate deliveryDate,
            BigDecimal costPricePerUnit,
            BigDecimal quantityConsumed,
            BigDecimal lotCost) {}
}
