package com.ppms.report;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.List;

@Data
@Builder(toBuilder = true)
public class BalanceSheetDetailResponse {

    private Long     id;
    private Long     pumpId;
    private String   reportType;
    private LocalDate reportDate;
    private String   shiftWindow;
    private String   periodLabel;
    private String   periodLabelCode;
    private Map<String, Object> periodLabelParams;
    private String   generatedByUserName;
    private OffsetDateTime generatedAt;
    private String   notes;

    /** Something the sheet summarises changed after generation; regenerate to refresh it. */
    private boolean  stale;
    private String   staleReason;
    private String   staleReasonCode;
    private Map<String, Object> staleReasonParams;
    /** Shifts of the report date still open when this live sheet for today was generated. */
    private int      openShiftCount;

    /**
     * Distinct shift definition names included in this report (DAY reports only).
     * Derived from the shiftName snapshot stored on each Shift at open time.
     * Null for SHIFT reports.
     */
    private List<String> includedShiftNames;

    // ── Cash summary ──────────────────────────────────────────────────────────
    private BigDecimal totalExpectedRevenue;
    private BigDecimal totalCashCollected;
    private BigDecimal totalUpiCollected;
    private BigDecimal totalCardCollected;
    private BigDecimal totalFleetCardCollected;
    private BigDecimal totalCreditSold;
    private BigDecimal totalCreditRecovered;
    /** Cash physically returned by operators for SHORT discrepancies resolved via CASH_RECOVERY on the report date. DAY reports only; 0 for SHIFT reports. */
    private BigDecimal totalCashRecovery;
    private BigDecimal cashDiscrepancy;

    // ── Fuel / profit summary ─────────────────────────────────────────────────
    private BigDecimal totalLitresSold;
    private BigDecimal totalLitresDelivered;
    private BigDecimal totalCostOfGoods;
    private BigDecimal totalGrossProfit;
    /**
     * Net Dip P/L = sum of all dip entries monetary amounts.
     * Negative = net loss (losses outweigh gains); Positive = net gain (surplus found).
     * Includes both MAINTENANCE_REMOVAL losses and DIP_CHECK variance gains/losses.
     */
    private BigDecimal totalDipNetAmount;
    /**
     * Net profit = gross profit + totalDipNetAmount.
     * totalDipNetAmount is signed: negative reduces profit (losses), positive increases it (gains).
     */
    private BigDecimal totalNetProfit;
    /** MDR and GST on MDR of settlements that reached the bank on the report date; subtracted in net profit. */
    private BigDecimal totalBankChargesAmount;
    /** Chargebacks and refunds taken on the report date; subtracted in net profit. */
    private BigDecimal totalChargebacksAmount;
    /**
     * True when the dip, product-sales or expense line items listed below no longer add up to the totals
     * stored at generation (e.g. an expense approved later). Net profit always uses the stored totals.
     */
    private boolean linesChangedSinceGenerated;

    /**
     * Live line items minus the total stored at generation, so the sheet shows how far each moved since then.
     * Net profit keeps the stored totals until the sheet is regenerated.
     */
    private BigDecimal dipNetChangeSinceGenerated;
    private BigDecimal productSalesProfitChangeSinceGenerated;
    private BigDecimal expensesChangeSinceGenerated;

    // ── Detail lines ──────────────────────────────────────────────────────────
    private List<BsFuelLineResponse>        fuelLines;
    private List<BsShiftLineResponse>       shiftLines;
    /**
     * Meter reading amendments (RESET / METER_REPLACED, or CUSTOM_READING on older rows) that occurred during this report period.
     * Informational only — no financial impact. Empty list when none occurred.
     */
    private List<MeterAmendmentLineResponse> meterAmendments;
    /**
     * Individual Dip P/L entries for this report period — one per FuelDipEntry (maintenance removal)
     * and one per DipCheck record. Sorted chronologically by recordedAt.
     * Empty list when no dip activity occurred.
     */
    private List<DipPlLineResponse> dipPlEntries;

    /**
     * Product sales (ancillary) summary for the report date.
     * Includes revenue, COGS, and gross margin for non-fuel product counter sales.
     * Only populated for DAY reports. Null for SHIFT reports or when there are no sales.
     */
    private ProductSalesSummary productSales;

    /**
     * Approved operational expenses for the report date.
     * Only populated for DAY reports. Null for SHIFT reports or when there are no approved expenses.
     */
    private ExpenseSummary expenses;

    /**
     * Payment settlement status for UPI, Card, and Fleet Card on the report date.
     * Shows what was collected in shifts vs what arrived in the bank (settled) on that date,
     * plus the cumulative pending wallet balance as context.
     * Only populated for DAY reports. Null for SHIFT reports.
     */
    private SettlementSummary settlementSummary;

    /** Sales and cash stay; purchase cost, the profit worked out from it, and dip money are left out. */
    public BalanceSheetDetailResponse withoutCost() {
        return toBuilder()
                .totalCostOfGoods(null)
                .totalGrossProfit(null)
                .totalDipNetAmount(null)
                .totalNetProfit(null)
                .dipNetChangeSinceGenerated(null)
                .productSalesProfitChangeSinceGenerated(null)
                .fuelLines(fuelLines == null ? null : fuelLines.stream().map(BsFuelLineResponse::withoutCost).toList())
                .dipPlEntries(dipPlEntries == null ? null : dipPlEntries.stream().map(DipPlLineResponse::withoutCost).toList())
                .productSales(productSales == null ? null : productSales.withoutCost())
                .build();
    }

    // ── Nested: ancillary product sales summary ────────────────────────────────

    @Data
    @Builder(toBuilder = true)
    public static class ProductSalesSummary {
        private java.math.BigDecimal totalRevenue;
        private java.math.BigDecimal totalCogs;
        private java.math.BigDecimal grossProfit;
        private java.util.List<ProductLine> productLines;

        ProductSalesSummary withoutCost() {
            return toBuilder().totalCogs(null).grossProfit(null)
                    .productLines(productLines == null ? null : productLines.stream()
                            .map(line -> line.toBuilder().cogs(null).build()).toList())
                    .build();
        }
    }

    @Data
    @Builder(toBuilder = true)
    public static class ProductLine {
        private Long   productId;
        private String productName;
        private int    unitsSold;
        private java.math.BigDecimal revenue;
        private java.math.BigDecimal cogs;
    }

    // ── Nested: approved expense summary ──────────────────────────────────────

    @Data
    @Builder
    public static class ExpenseSummary {
        private java.math.BigDecimal totalAmount;
        private java.util.List<ExpenseLine> lines;
    }

    @Data
    @Builder
    public static class ExpenseLine {
        private Long   id;
        private String category;
        private String description;
        private java.math.BigDecimal amount;
        private String recordedByName;
    }

    // ── Nested: settlement summary (DAY reports only) ──────────────────────────

    @Data
    @Builder
    public static class SettlementSummary {
        /** Amount settled (arrived in bank) on the report date, per payment type. */
        private java.math.BigDecimal upiSettledOnDate;
        private java.math.BigDecimal cardSettledOnDate;
        private java.math.BigDecimal fleetCardSettledOnDate;
        /**
         * Cumulative wallet balance as of the report date:
         * pending = SUM(collected in all shifts up to reportDate) − SUM(all settlements up to reportDate)
         * A positive value means funds are still in transit and not yet credited to the bank account.
         */
        private java.math.BigDecimal walletUpiPending;
        private java.math.BigDecimal walletCardPending;
        private java.math.BigDecimal walletFleetCardPending;
        /** MDR and GST on MDR of the settlements that reached the bank on the report date. */
        private java.math.BigDecimal bankChargesOnDate;
        /** Chargebacks and refunds the bank took on the report date. */
        private java.math.BigDecimal chargebacksOnDate;
        private java.util.List<ChargebackLine> chargebackLines;
        /** Individual settlement entries recorded for the report date — for drill-down. */
        private java.util.List<SettlementLine> settlementsOnDate;
    }

    @Data
    @Builder
    public static class ChargebackLine {
        private Long   id;
        private String kind;
        private String paymentType;
        private java.math.BigDecimal amount;
        private String reference;
        private String reason;
    }

    @Data
    @Builder
    public static class SettlementLine {
        private Long   id;
        private String paymentType;
        private java.math.BigDecimal amountReceived;
        private java.math.BigDecimal grossAmount;
        private java.math.BigDecimal mdrAmount;
        private java.math.BigDecimal gstOnMdrAmount;
        private java.math.BigDecimal netAmount;
        private String notes;
        private String recordedByUserName;
        private java.time.OffsetDateTime createdAt;
    }
}
