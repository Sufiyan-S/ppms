package com.ppms.attention;

import com.ppms.adjustment.MeterAdjustmentStatus;
import com.ppms.adjustment.NozzleReadingAdjustmentRepository;
import com.ppms.cash.CashDropRepository;
import com.ppms.cash.CashDropService;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.common.text.CodedText;
import com.ppms.common.text.ServerTextCodes;
import com.ppms.common.time.BusinessClock;
import com.ppms.credit.CreditAgingResponse;
import com.ppms.credit.CreditAgingService;
import com.ppms.credit.CreditPayment;
import com.ppms.credit.CreditPaymentRepository;
import com.ppms.credit.CreditStatus;
import com.ppms.dayclose.DayCloseRepository;
import com.ppms.dayclose.DayCloseStatus;
import com.ppms.document.PumpDocument;
import com.ppms.document.PumpDocumentRepository;
import com.ppms.expense.ExpenseApprovalStatus;
import com.ppms.expense.PumpExpenseRepository;
import com.ppms.fuel.GlobalFuelPrice;
import com.ppms.fuel.GlobalFuelPriceRepository;
import com.ppms.inventory.DipCheckRepository;
import com.ppms.inventory.ShortageClaimQueryService;
import com.ppms.inventory.WetStockLossAlertService;
import com.ppms.invoice.CreditInvoiceService;
import com.ppms.pump.NozzleCalibrationLog;
import com.ppms.pump.NozzleCalibrationLogRepository;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.pump.PumpService;
import com.ppms.pump.PumpShiftDefinitionRepository;
import com.ppms.pump.TankStatus;
import com.ppms.pump.UndergroundTank;
import com.ppms.pump.UndergroundTankRepository;
import com.ppms.report.BalanceSheet;
import com.ppms.report.BalanceSheetReportType;
import com.ppms.report.BalanceSheetRepository;
import com.ppms.settlement.PaymentSettlementRepository;
import com.ppms.settlement.SettlementPaymentType;
import com.ppms.shift.Shift;
import com.ppms.shift.ShiftFuelReadingRepository;
import com.ppms.shift.ShiftRepository;
import com.ppms.shift.ShiftStatus;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The ranked list of things an Owner, Admin or Accountant should act on today. Each check reads its records for the
 * whole pump in a fixed number of queries; Accountants see only the credit checks, the records their role can open.
 */
@Service
@RequiredArgsConstructor
public class AttentionService {

    static final int INVESTIGATION_DAYS = 7;
    static final int SETTLEMENT_GRACE_DAYS = 2;
    static final int BALANCE_SHEET_LOOKBACK_DAYS = 7;
    static final int STALE_SHEET_LOOKBACK_DAYS = 30;
    static final int DOCUMENT_WARNING_DAYS = 30;
    static final int CALIBRATION_WARNING_DAYS = 7;
    private static final int DOCUMENT_PAGE_SIZE = 500;

    private static final String APPROVALS_PATH = "/dashboard/approvals";
    private static final String DISCREPANCIES_PATH = "/dashboard/shifts?history=discrepancies";
    private static final String SHIFTS_PATH = "/dashboard/shifts?history=all";
    private static final String OVERDUE_CREDIT_PATH = "/dashboard/credit?tab=ledger&filter=overdue";
    private static final String OVER_LIMIT_CREDIT_PATH = "/dashboard/credit?tab=ledger&filter=over-limit";
    private static final String SETTLEMENTS_PATH = "/dashboard/settlements";
    private static final String BALANCE_SHEETS_PATH = "/dashboard/balance-sheets";
    private static final String DOCUMENTS_PATH = "/dashboard/documents";
    private static final String CALIBRATION_PATH = "/dashboard/calibration";
    private static final String SETUP_PATH = "/dashboard/setup";
    private static final String RECONCILIATION_PATH = "/dashboard/inventory?tab=reconciliation";
    private static final String INVENTORY_PATH = "/dashboard/inventory";
    private static final String CLAIMS_PATH = "/dashboard/inventory?tab=claims";
    private static final String SAFE_PATH = "/dashboard/cash?tab=safe";
    private static final String DAY_CLOSE_APPROVALS_PATH = "/dashboard/day-close?view=approvals";

    private static final Comparator<AttentionItem> MOST_URGENT_FIRST = Comparator
            .comparing(AttentionItem::severity)
            .thenComparing(AttentionItem::amount, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(AttentionItem::count, Comparator.reverseOrder());

    private final PumpService pumpService;
    private final PumpLocationRepository pumpLocationRepository;
    private final PumpExpenseRepository expenseRepository;
    private final CreditPaymentRepository creditPaymentRepository;
    private final CreditAgingService creditAgingService;
    private final ShiftRepository shiftRepository;
    private final PaymentSettlementRepository settlementRepository;
    private final BalanceSheetRepository balanceSheetRepository;
    private final PumpDocumentRepository documentRepository;
    private final NozzleCalibrationLogRepository calibrationLogRepository;
    private final GlobalFuelPriceRepository fuelPriceRepository;
    private final UndergroundTankRepository tankRepository;
    private final PumpShiftDefinitionRepository shiftDefinitionRepository;
    private final DipCheckRepository dipCheckRepository;
    private final ShiftFuelReadingRepository fuelReadingRepository;
    private final WetStockLossAlertService wetStockLossAlertService;
    private final ShortageClaimQueryService shortageClaimQueryService;
    private final CashDropService cashDropService;
    private final DayCloseRepository dayCloseRepository;
    private final NozzleReadingAdjustmentRepository meterAdjustmentRepository;
    private final BusinessClock businessClock;

    /** The pump's items with the credit aging they were built from. */
    public record PumpAttention(List<AttentionItem> items, CreditAgingResponse creditAging) {
    }

    @Transactional(readOnly = true)
    public List<AttentionItem> itemsForPump(Long pumpId, User currentUser) {
        return itemsAndCreditAgingForPump(pumpId, currentUser).items();
    }

    @Transactional(readOnly = true)
    public PumpAttention itemsAndCreditAgingForPump(Long pumpId, User currentUser) {
        PumpLocation pump = pumpLocationRepository.findById(pumpId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.PUMP, "Pump not found"));
        PumpAttention attention = checksFor(pump, currentUser);
        attention.items().sort(MOST_URGENT_FIRST);
        return attention;
    }

    /** Every pump the user can open, the pump named on each item. */
    @Transactional(readOnly = true)
    public List<AttentionItem> itemsForMyPumps(User currentUser) {
        List<AttentionItem> items = new ArrayList<>();
        for (PumpLocation pump : pumpService.findMyPumps(currentUser)) {
            items.addAll(checksFor(pump, currentUser).items());
        }
        items.sort(MOST_URGENT_FIRST);
        return items;
    }

    private PumpAttention checksFor(PumpLocation pump, User currentUser) {
        List<AttentionItem> items = new ArrayList<>();
        Item item = new Item(pump);
        List<CreditPayment> pendingPayments = creditPaymentRepository.findPendingApprovalByPumpId(pump.getId());
        CreditAgingResponse creditAging = creditAgingService.agingOfPump(pump.getId(), pendingPayments);
        addCreditItems(items, item, creditAging.clients());
        if (currentUser.getRole() == UserRole.ACCOUNTANT) {
            return new PumpAttention(items, creditAging);
        }
        List<UndergroundTank> tanks = tankRepository.findByPumpId(pump.getId());
        addPendingApprovals(items, item, pump.getId(), pendingPayments);
        addPendingCashDrops(items, item, pump.getId());
        addUnapprovedDayCloses(items, item, pump.getId());
        addShortages(items, item, pump.getId());
        addUnsettledPayments(items, item, pump.getId());
        addBalanceSheets(items, item, pump.getId());
        addShifts(items, item, pump.getId());
        addDocuments(items, item, pump.getId());
        addCalibrations(items, item, pump.getId());
        addWetStock(items, item, pump.getId(), tanks);
        addOverdueShortageClaims(items, item, pump.getId());
        addSetupAndPrices(items, item, pump, tanks);
        return new PumpAttention(items, creditAging);
    }

    private void addCreditItems(List<AttentionItem> items, Item item, List<CreditAgingResponse.Row> rows) {
        List<CreditAgingResponse.Row> overdue = rows.stream().filter(row -> row.daysOverdue() > 0).toList();
        if (!overdue.isEmpty()) {
            items.add(item.of(AttentionType.OVERDUE_CREDIT, AttentionSeverity.HIGH, overdue.size(),
                    sumOf(overdue.stream().map(CreditAgingResponse.Row::outstanding).toList()),
                    counted(ServerTextCodes.ATTENTION_OVERDUE_CREDIT, overdue.size(),
                            plural(overdue.size(), "credit client") + " past the billing cycle without paying"),
                    OVERDUE_CREDIT_PATH));
        }
        List<CreditAgingResponse.Row> overLimit = rows.stream()
                .filter(row -> row.creditStatus() == CreditStatus.OVER_LIMIT).toList();
        if (!overLimit.isEmpty()) {
            items.add(item.of(AttentionType.OVER_LIMIT_CREDIT, AttentionSeverity.MEDIUM, overLimit.size(),
                    sumOf(overLimit.stream().map(CreditAgingResponse.Row::outstanding).toList()),
                    counted(ServerTextCodes.ATTENTION_OVER_LIMIT_CREDIT, overLimit.size(),
                            plural(overLimit.size(), "credit client") + " at or over the credit limit"),
                    OVER_LIMIT_CREDIT_PATH));
        }
    }

    /** The amount is the money of the expenses and credit payments; meter adjustments only add to the count. */
    private void addPendingApprovals(List<AttentionItem> items, Item item, Long pumpId, List<CreditPayment> payments) {
        long expenseCount = expenseRepository.countByPumpIdAndApprovalStatus(pumpId, ExpenseApprovalStatus.PENDING_APPROVAL);
        BigDecimal expenseAmount = expenseRepository.sumAmountByPumpIdAndApprovalStatus(pumpId, ExpenseApprovalStatus.PENDING_APPROVAL);
        long adjustmentCount = meterAdjustmentRepository.countByPumpIdAndStatus(pumpId, MeterAdjustmentStatus.PENDING_APPROVAL);
        long total = expenseCount + payments.size() + adjustmentCount;
        if (total == 0) {
            return;
        }
        BigDecimal amount = adjustmentCount == total ? null : sumOf(List.of(expenseAmount,
                sumOf(payments.stream().map(CreditPayment::getAmount).toList())));
        String waiting = " waiting for your approval";
        CodedText reason;
        if (adjustmentCount == total) {
            reason = counted(ServerTextCodes.ATTENTION_PENDING_METER_ADJUSTMENTS, adjustmentCount,
                    plural(adjustmentCount, "meter adjustment") + waiting);
        } else if (adjustmentCount > 0) {
            reason = counted(ServerTextCodes.ATTENTION_PENDING_APPROVAL_ITEMS, total, plural(total, "item") + waiting);
        } else if (payments.isEmpty()) {
            reason = counted(ServerTextCodes.ATTENTION_PENDING_EXPENSES, expenseCount, plural(expenseCount, "expense") + waiting);
        } else if (expenseCount == 0) {
            reason = counted(ServerTextCodes.ATTENTION_PENDING_CREDIT_PAYMENTS, payments.size(),
                    plural(payments.size(), "credit payment") + waiting);
        } else {
            reason = new CodedText(ServerTextCodes.ATTENTION_PENDING_EXPENSES_AND_CREDIT_PAYMENTS,
                    params("expenseCount", expenseCount, "paymentCount", payments.size()),
                    plural(expenseCount, "expense") + " and " + plural(payments.size(), "credit payment") + waiting);
        }
        items.add(item.of(AttentionType.PENDING_APPROVALS, AttentionSeverity.MEDIUM, total, amount, reason, APPROVALS_PATH));
    }

    private void addPendingCashDrops(List<AttentionItem> items, Item item, Long pumpId) {
        CashDropRepository.DropTotal pending = cashDropService.pendingTotal(pumpId);
        if (pending.getDropCount() == 0) {
            return;
        }
        items.add(item.of(AttentionType.PENDING_CASH_DROPS, AttentionSeverity.HIGH, pending.getDropCount(),
                pending.getAmount().setScale(2, RoundingMode.HALF_UP),
                counted(ServerTextCodes.ATTENTION_PENDING_CASH_DROPS, pending.getDropCount(),
                        plural(pending.getDropCount(), "cash drop") + " waiting to be confirmed in the safe"),
                SAFE_PATH));
    }

    private void addUnapprovedDayCloses(List<AttentionItem> items, Item item, Long pumpId) {
        long unapproved = dayCloseRepository.countByPumpIdAndStatus(pumpId, DayCloseStatus.CLOSED);
        if (unapproved == 0) {
            return;
        }
        items.add(item.of(AttentionType.DAY_CLOSES_UNAPPROVED, AttentionSeverity.MEDIUM, unapproved, null,
                counted(ServerTextCodes.ATTENTION_DAY_CLOSES_UNAPPROVED, unapproved,
                        plural(unapproved, "closed day") + " waiting for your approval"),
                DAY_CLOSE_APPROVALS_PATH));
    }

    private void addShortages(List<AttentionItem> items, Item item, Long pumpId) {
        List<Shift> shortages = shiftRepository.findUnresolvedShortagesByPumpId(pumpId);
        List<Shift> escalated = shortages.stream()
                .filter(shift -> shift.getStatus() == ShiftStatus.CLOSED_DISCREPANCY_PENDING_APPROVAL)
                .toList();
        if (!escalated.isEmpty()) {
            items.add(item.of(AttentionType.ESCALATED_SHORTAGES, AttentionSeverity.HIGH, escalated.size(),
                    sumOf(escalated.stream().map(Shift::getDiscrepancyAmount).toList()),
                    counted(ServerTextCodes.ATTENTION_ESCALATED_SHORTAGES, escalated.size(),
                            plural(escalated.size(), "cash shortage") + " escalated to you for a decision"),
                    DISCREPANCIES_PATH));
        }
        var cutoff = businessClock.startOfDay(businessClock.today().minusDays(INVESTIGATION_DAYS));
        List<Shift> longInvestigations = shortages.stream()
                .filter(shift -> shift.getInvestigationStartedAt() != null && shift.getInvestigationStartedAt().isBefore(cutoff))
                .toList();
        if (!longInvestigations.isEmpty()) {
            items.add(item.of(AttentionType.LONG_INVESTIGATIONS, AttentionSeverity.MEDIUM, longInvestigations.size(),
                    sumOf(longInvestigations.stream().map(Shift::getDiscrepancyAmount).toList()),
                    new CodedText(ServerTextCodes.ATTENTION_LONG_INVESTIGATIONS,
                            params("count", longInvestigations.size(), "days", INVESTIGATION_DAYS),
                            plural(longInvestigations.size(), "cash shortage") + " under investigation for more than "
                                    + INVESTIGATION_DAYS + " days"),
                    DISCREPANCIES_PATH));
        }
    }

    /**
     * Settlements clear the oldest collections first, so what is still unsettled from collections dated before the
     * grace period is everything collected up to then less everything settled so far.
     */
    private void addUnsettledPayments(List<AttentionItem> items, Item item, Long pumpId) {
        LocalDate lastDueDate = businessClock.today().minusDays(SETTLEMENT_GRACE_DAYS + 1L);
        Map<SettlementPaymentType, BigDecimal> collected = Map.of(
                SettlementPaymentType.UPI, orZero(shiftRepository.sumUpiCollectedByPumpIdAsOf(pumpId, lastDueDate)),
                SettlementPaymentType.CARD, orZero(shiftRepository.sumCardCollectedByPumpIdAsOf(pumpId, lastDueDate)),
                SettlementPaymentType.FLEET_CARD, orZero(shiftRepository.sumFleetCardCollectedByPumpIdAsOf(pumpId, lastDueDate)));
        List<BigDecimal> late = new ArrayList<>();
        collected.forEach((type, amount) -> {
            BigDecimal unsettled = amount.subtract(orZero(settlementRepository.sumAmountByPumpIdAndPaymentType(pumpId, type)));
            if (unsettled.signum() > 0) {
                late.add(unsettled);
            }
        });
        if (!late.isEmpty()) {
            items.add(item.of(AttentionType.UNSETTLED_PAYMENTS, AttentionSeverity.MEDIUM, late.size(), sumOf(late),
                    CodedText.of(ServerTextCodes.ATTENTION_UNSETTLED_PAYMENTS, "days", SETTLEMENT_GRACE_DAYS,
                            "UPI, card or fleet card money not received in the bank more than "
                                    + SETTLEMENT_GRACE_DAYS + " days after collection"),
                    SETTLEMENTS_PATH));
        }
    }

    private void addBalanceSheets(List<AttentionItem> items, Item item, Long pumpId) {
        LocalDate today = businessClock.today();
        List<BalanceSheet> sheets = balanceSheetRepository.findByPumpIdAndReportDateBetweenOrderByReportDateDescGeneratedAtDesc(
                pumpId, today.minusDays(STALE_SHEET_LOOKBACK_DAYS), today);
        Set<LocalDate> daysWithDaySheet = sheets.stream()
                .filter(sheet -> sheet.getReportType() == BalanceSheetReportType.DAY)
                .map(BalanceSheet::getReportDate)
                .collect(Collectors.toSet());
        long missingDays = shiftRepository.collectionsGroupedByDate(pumpId, today.minusDays(BALANCE_SHEET_LOOKBACK_DAYS),
                        today.minusDays(1)).stream()
                .map(row -> (LocalDate) row[0])
                .filter(date -> !daysWithDaySheet.contains(date))
                .count();
        long staleSheets = sheets.stream().filter(BalanceSheet::isStale).count();
        if (missingDays + staleSheets == 0) {
            return;
        }
        String missingText = plural(missingDays, "recent day") + " with closed shifts but no day balance sheet";
        String staleText = plural(staleSheets, "balance sheet") + " out of date after later changes";
        CodedText reason;
        if (staleSheets == 0) {
            reason = counted(ServerTextCodes.ATTENTION_MISSING_DAY_SHEETS, missingDays, missingText);
        } else if (missingDays == 0) {
            reason = counted(ServerTextCodes.ATTENTION_STALE_SHEETS, staleSheets, staleText);
        } else {
            reason = new CodedText(ServerTextCodes.ATTENTION_MISSING_AND_STALE_SHEETS,
                    params("missingCount", missingDays, "staleCount", staleSheets), missingText + "; " + staleText);
        }
        items.add(item.of(AttentionType.BALANCE_SHEETS, staleSheets > 0 ? AttentionSeverity.MEDIUM : AttentionSeverity.LOW,
                missingDays + staleSheets, null, reason, BALANCE_SHEETS_PATH));
    }

    private void addShifts(List<AttentionItem> items, Item item, Long pumpId) {
        Map<ShiftStatus, Long> openByStatus = new HashMap<>();
        for (Object[] row : shiftRepository.countOpenShiftsByPumpAndStatus(List.of(pumpId))) {
            openByStatus.put((ShiftStatus) row[1], (Long) row[2]);
        }
        long autoClosed = openByStatus.getOrDefault(ShiftStatus.AUTO_CLOSED_OVERDUE, 0L);
        if (autoClosed > 0) {
            items.add(item.of(AttentionType.AUTO_CLOSED_SHIFTS, AttentionSeverity.HIGH, autoClosed, null,
                    counted(ServerTextCodes.ATTENTION_AUTO_CLOSED_SHIFTS, autoClosed,
                            plural(autoClosed, "shift") + " closed automatically without closing meter readings"),
                    SHIFTS_PATH));
        }
        long overdue = openByStatus.getOrDefault(ShiftStatus.OPEN_OVERDUE, 0L);
        if (overdue > 0) {
            items.add(item.of(AttentionType.OVERDUE_SHIFTS, AttentionSeverity.MEDIUM, overdue, null,
                    counted(ServerTextCodes.ATTENTION_OVERDUE_SHIFTS, overdue,
                            plural(overdue, "shift") + " still open past the scheduled end"),
                    SHIFTS_PATH));
        }
    }

    private void addDocuments(List<AttentionItem> items, Item item, Long pumpId) {
        LocalDate today = businessClock.today();
        List<PumpDocument> expiring = documentRepository
                .findByPumpIdOrderByExpiryDateAsc(pumpId, PageRequest.of(0, DOCUMENT_PAGE_SIZE)).stream()
                .filter(doc -> doc.getExpiryDate() != null && !doc.getExpiryDate().isAfter(today.plusDays(DOCUMENT_WARNING_DAYS)))
                .toList();
        if (expiring.isEmpty()) {
            return;
        }
        long expired = expiring.stream().filter(doc -> doc.getExpiryDate().isBefore(today)).count();
        long expiringSoon = expiring.size() - expired;
        String expiredText = plural(expired, "document") + " expired";
        String expiringText = plural(expiringSoon, "document") + " expiring within " + DOCUMENT_WARNING_DAYS + " days";
        CodedText reason;
        if (expiringSoon == 0) {
            reason = counted(ServerTextCodes.ATTENTION_EXPIRED_DOCUMENTS, expired, expiredText);
        } else if (expired == 0) {
            reason = new CodedText(ServerTextCodes.ATTENTION_EXPIRING_DOCUMENTS,
                    params("count", expiringSoon, "days", DOCUMENT_WARNING_DAYS), expiringText);
        } else {
            Map<String, Object> params = params("expiredCount", expired, "expiringCount", expiringSoon);
            params.put("days", DOCUMENT_WARNING_DAYS);
            reason = new CodedText(ServerTextCodes.ATTENTION_EXPIRED_AND_EXPIRING_DOCUMENTS, params,
                    expiredText + " and " + expiringText);
        }
        items.add(item.of(AttentionType.EXPIRING_DOCUMENTS, expired > 0 ? AttentionSeverity.HIGH : AttentionSeverity.MEDIUM,
                expiring.size(), null, reason, DOCUMENTS_PATH));
    }

    private void addCalibrations(List<AttentionItem> items, Item item, Long pumpId) {
        LocalDate today = businessClock.today();
        List<NozzleCalibrationLog> overdue = calibrationLogRepository.findOverdueCalibrations(pumpId, today);
        Set<Long> nozzleIds = new HashSet<>();
        overdue.forEach(calibration -> nozzleIds.add(calibration.getNozzleId()));
        boolean anyOverdue = !nozzleIds.isEmpty();
        calibrationLogRepository.findCalibrationsDueBetween(pumpId, today, today.plusDays(CALIBRATION_WARNING_DAYS))
                .forEach(calibration -> nozzleIds.add(calibration.getNozzleId()));
        if (nozzleIds.isEmpty()) {
            return;
        }
        items.add(item.of(AttentionType.CALIBRATIONS_DUE, anyOverdue ? AttentionSeverity.HIGH : AttentionSeverity.MEDIUM,
                nozzleIds.size(), null, calibrationReason(nozzleIds.size(), anyOverdue), CALIBRATION_PATH));
    }

    private static CodedText calibrationReason(int nozzleCount, boolean anyOverdue) {
        String nozzles = plural(nozzleCount, "nozzle");
        if (anyOverdue) {
            return counted(ServerTextCodes.ATTENTION_CALIBRATIONS_OVERDUE, nozzleCount, nozzles + " with calibration due or overdue");
        }
        return new CodedText(ServerTextCodes.ATTENTION_CALIBRATIONS_DUE_SOON,
                params("count", nozzleCount, "days", CALIBRATION_WARNING_DAYS),
                nozzles + " due for calibration within " + CALIBRATION_WARNING_DAYS + " days");
    }

    private void addWetStock(List<AttentionItem> items, Item item, Long pumpId, List<UndergroundTank> tanks) {
        int tanksLosing = wetStockLossAlertService.tanksWithLossAboveLimit(pumpId).size();
        if (tanksLosing > 0) {
            int days = WetStockLossAlertService.WINDOW_DAYS;
            items.add(item.of(AttentionType.WET_STOCK_LOSS, AttentionSeverity.HIGH, tanksLosing, null,
                    new CodedText(ServerTextCodes.ATTENTION_WET_STOCK_LOSS, params("count", tanksLosing, "days", days),
                            plural(tanksLosing, "tank") + " losing more fuel than its limit over the last " + days + " days"),
                    RECONCILIATION_PATH));
        }
        Object[] shortfall = fuelReadingRepository.summariseUncoveredShortfallsByPumpId(pumpId).get(0);
        long shiftsShort = (Long) shortfall[0];
        if (shiftsShort > 0) {
            BigDecimal litres = ((BigDecimal) shortfall[1]).setScale(2, RoundingMode.HALF_UP);
            Map<String, Object> shortfallParams = new LinkedHashMap<>();
            shortfallParams.put("count", shiftsShort);
            shortfallParams.put("litres", litres.toPlainString());
            items.add(item.of(AttentionType.STOCK_SHORTFALL, AttentionSeverity.HIGH, shiftsShort, null,
                    new CodedText(ServerTextCodes.ATTENTION_STOCK_SHORTFALL, shortfallParams,
                            "Stock went negative: " + plural(shiftsShort, "shift") + " sold " + litres.toPlainString()
                                    + " L more than the tanks held — record the missing delivery"),
                    INVENTORY_PATH));
        }
        long tanksWithoutDip = tanksWithoutDipYesterday(pumpId, tanks);
        if (tanksWithoutDip > 0) {
            items.add(item.of(AttentionType.MISSING_DIPS, AttentionSeverity.LOW, tanksWithoutDip, null,
                    counted(ServerTextCodes.ATTENTION_MISSING_DIPS, tanksWithoutDip,
                            plural(tanksWithoutDip, "tank") + " with no dip reading yesterday"),
                    INVENTORY_PATH));
        }
    }

    private void addOverdueShortageClaims(List<AttentionItem> items, Item item, Long pumpId) {
        ShortageClaimQueryService.OverdueClaims overdue = shortageClaimQueryService.overdueClaims(pumpId, businessClock.now());
        if (overdue.count() == 0) {
            return;
        }
        int days = ShortageClaimQueryService.OPEN_CLAIM_ATTENTION_DAYS;
        items.add(item.of(AttentionType.SHORTAGE_CLAIMS_OPEN, AttentionSeverity.MEDIUM, overdue.count(), overdue.amount(),
                new CodedText(ServerTextCodes.ATTENTION_SHORTAGE_CLAIMS_OPEN, params("count", overdue.count(), "days", days),
                        plural(overdue.count(), "shortage claim") + " raised more than " + days
                                + " days ago still waiting for the supplier"),
                CLAIMS_PATH));
    }

    /** Active tanks holding fuel that already existed yesterday but had no dip taken during it. */
    private long tanksWithoutDipYesterday(Long pumpId, List<UndergroundTank> tanks) {
        LocalDate yesterday = businessClock.today().minusDays(1);
        var yesterdayStart = businessClock.startOfDay(yesterday);
        var todayStart = businessClock.startOfDay(yesterday.plusDays(1));
        Set<Long> dipped = new HashSet<>(dipCheckRepository.findTankIdsDippedBetween(pumpId, yesterdayStart, todayStart));
        return tanks.stream()
                .filter(tank -> tank.getStatus() == TankStatus.ACTIVE)
                .filter(tank -> tank.getCurrentStock().signum() > 0)
                .filter(tank -> tank.getCreatedAt().isBefore(yesterdayStart))
                .map(UndergroundTank::getId)
                .filter(tankId -> !dipped.contains(tankId))
                .count();
    }

    private void addSetupAndPrices(List<AttentionItem> items, Item item, PumpLocation pump, List<UndergroundTank> tanks) {
        LocalDate today = businessClock.today();
        List<GlobalFuelPrice> prices = fuelPriceRepository.findCurrentPricesForPump(pump.getId());
        Map<String, String> missing = new LinkedHashMap<>();
        if (!CreditInvoiceService.hasGstDetails(pump)) {
            missing.put("GST_DETAILS", "GST details");
        }
        if (tanks.stream().allMatch(tank -> tank.getStatus() == TankStatus.DECOMMISSIONED)) {
            missing.put("TANKS", "tanks");
        }
        if (prices.isEmpty()) {
            missing.put("FUEL_PRICES", "fuel prices");
        }
        if (shiftDefinitionRepository.findActiveForPumpOnDate(pump.getId(), today).isEmpty()) {
            missing.put("SHIFT_TIMINGS", "shift timings");
        }
        if (!missing.isEmpty()) {
            items.add(item.of(AttentionType.SETUP_INCOMPLETE, AttentionSeverity.MEDIUM, missing.size(), null,
                    CodedText.of(ServerTextCodes.ATTENTION_SETUP_INCOMPLETE, "missingCodes", List.copyOf(missing.keySet()),
                            "Setup is missing " + String.join(", ", missing.values())),
                    SETUP_PATH));
        }
        boolean pricesFromEarlierDay = prices.stream().anyMatch(price ->
                price.getEffectiveFrom().atZoneSameInstant(businessClock.zone()).toLocalDate().isBefore(today));
        if (pricesFromEarlierDay) {
            items.add(item.of(AttentionType.STALE_FUEL_PRICES, AttentionSeverity.LOW, 1, null,
                    CodedText.of(ServerTextCodes.ATTENTION_STALE_FUEL_PRICES,
                            "Fuel prices were last set before today — confirm or update them"),
                    SETUP_PATH));
        }
    }

    private static BigDecimal sumOf(List<BigDecimal> amounts) {
        return amounts.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal orZero(BigDecimal amount) {
        return amount != null ? amount : BigDecimal.ZERO;
    }

    private static String plural(long count, String noun) {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    private static CodedText counted(String code, long count, String text) {
        return CodedText.of(code, "count", count, text);
    }

    private static Map<String, Object> params(String firstName, long firstValue, String secondName, long secondValue) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(firstName, firstValue);
        params.put(secondName, secondValue);
        return params;
    }

    private record Item(PumpLocation pump) {
        AttentionItem of(AttentionType type, AttentionSeverity severity, long count, BigDecimal amount,
                         CodedText reason, String targetPath) {
            return new AttentionItem(type, severity, pump.getId(), pump.getName(), count, amount,
                    reason.text(), reason.code(), reason.params(), targetPath);
        }
    }
}
