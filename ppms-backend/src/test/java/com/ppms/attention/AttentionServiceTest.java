package com.ppms.attention;

import com.ppms.adjustment.MeterAdjustmentStatus;
import com.ppms.adjustment.NozzleReadingAdjustmentRepository;
import com.ppms.cash.CashDropRepository;
import com.ppms.cash.CashDropService;
import com.ppms.common.time.BusinessClock;
import com.ppms.credit.CreditAgingResponse;
import com.ppms.credit.CreditAgingService;
import com.ppms.credit.CreditPaymentRepository;
import com.ppms.dayclose.DayCloseRepository;
import com.ppms.document.PumpDocumentRepository;
import com.ppms.expense.PumpExpenseRepository;
import com.ppms.fuel.GlobalFuelPriceRepository;
import com.ppms.inventory.DipCheckRepository;
import com.ppms.inventory.ShortageClaimQueryService;
import com.ppms.inventory.WetStockLossAlertService;
import com.ppms.pump.NozzleCalibrationLogRepository;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.pump.PumpService;
import com.ppms.pump.PumpShiftDefinitionRepository;
import com.ppms.pump.UndergroundTankRepository;
import com.ppms.report.BalanceSheetRepository;
import com.ppms.settlement.PaymentSettlementRepository;
import com.ppms.shift.ShiftFuelReadingRepository;
import com.ppms.shift.ShiftRepository;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AttentionServiceTest {

    private static final Long PUMP_ID = 7L;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    private final PumpLocationRepository pumpLocationRepository = mock(PumpLocationRepository.class);
    private final CreditPaymentRepository creditPaymentRepository = mock(CreditPaymentRepository.class);
    private final CreditAgingService creditAgingService = mock(CreditAgingService.class);
    private final UndergroundTankRepository tankRepository = mock(UndergroundTankRepository.class);
    private final ShiftFuelReadingRepository fuelReadingRepository = mock(ShiftFuelReadingRepository.class);
    private final ShortageClaimQueryService shortageClaimQueryService = mock(ShortageClaimQueryService.class);
    private final CashDropService cashDropService = mock(CashDropService.class);
    private final BusinessClock businessClock = mock(BusinessClock.class);
    private final PumpExpenseRepository expenseRepository = mock(PumpExpenseRepository.class);
    private final NozzleReadingAdjustmentRepository meterAdjustmentRepository = mock(NozzleReadingAdjustmentRepository.class);

    private final AttentionService service = new AttentionService(mock(PumpService.class), pumpLocationRepository,
            expenseRepository, creditPaymentRepository, creditAgingService, mock(ShiftRepository.class),
            mock(PaymentSettlementRepository.class), mock(BalanceSheetRepository.class), mock(PumpDocumentRepository.class),
            mock(NozzleCalibrationLogRepository.class), mock(GlobalFuelPriceRepository.class), tankRepository,
            mock(PumpShiftDefinitionRepository.class), mock(DipCheckRepository.class), fuelReadingRepository,
            mock(WetStockLossAlertService.class), shortageClaimQueryService, cashDropService,
            mock(DayCloseRepository.class), meterAdjustmentRepository, businessClock);

    private final CreditAgingResponse creditAging = new CreditAgingResponse(
            new CreditAgingResponse.Summary(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0), List.of());

    @BeforeEach
    void setUp() {
        PumpLocation pump = new PumpLocation();
        pump.setId(PUMP_ID);
        when(pumpLocationRepository.findById(PUMP_ID)).thenReturn(Optional.of(pump));
        when(creditAgingService.agingOfPump(eq(PUMP_ID), anyList())).thenReturn(creditAging);
        when(cashDropService.pendingTotal(PUMP_ID)).thenReturn(mock(CashDropRepository.DropTotal.class));
        when(fuelReadingRepository.summariseUncoveredShortfallsByPumpId(PUMP_ID))
                .thenReturn(List.<Object[]>of(new Object[]{0L, BigDecimal.ZERO}));
        when(shortageClaimQueryService.overdueClaims(eq(PUMP_ID), any()))
                .thenReturn(new ShortageClaimQueryService.OverdueClaims(0, BigDecimal.ZERO));
        when(businessClock.today()).thenReturn(TODAY);
        when(businessClock.now()).thenReturn(OffsetDateTime.of(2026, 11, 27, 22, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30)));
        when(businessClock.zone()).thenReturn(ZoneId.of("Asia/Kolkata"));
        when(businessClock.startOfDay(any())).thenReturn(OffsetDateTime.of(2026, 11, 27, 0, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30)));
    }

    @Test
    void dayCloseChecksReadCreditAgingPendingPaymentsAndTanksOnce() {
        AttentionService.PumpAttention attention = service.itemsAndCreditAgingForPump(PUMP_ID, user(UserRole.OWNER));

        assertThat(attention.creditAging()).isSameAs(creditAging);
        verify(creditAgingService, times(1)).agingOfPump(anyLong(), anyList());
        verify(creditPaymentRepository, times(1)).findPendingApprovalByPumpId(PUMP_ID);
        verify(tankRepository, times(1)).findByPumpId(PUMP_ID);
    }

    @Test
    void pendingMeterAdjustmentsAloneAreCountedWithoutAnAmount() {
        when(meterAdjustmentRepository.countByPumpIdAndStatus(PUMP_ID, MeterAdjustmentStatus.PENDING_APPROVAL)).thenReturn(2L);

        AttentionItem approvals = pendingApprovals();

        assertThat(approvals.count()).isEqualTo(2);
        assertThat(approvals.amount()).isNull();
        assertThat(approvals.reasonCode()).isEqualTo("ATTENTION_PENDING_METER_ADJUSTMENTS");
        assertThat(approvals.reason()).isEqualTo("2 meter adjustments waiting for your approval");
    }

    @Test
    void pendingMeterAdjustmentsWithExpensesAreCountedAsItems() {
        when(meterAdjustmentRepository.countByPumpIdAndStatus(PUMP_ID, MeterAdjustmentStatus.PENDING_APPROVAL)).thenReturn(1L);
        when(expenseRepository.countByPumpIdAndApprovalStatus(eq(PUMP_ID), any())).thenReturn(2L);
        when(expenseRepository.sumAmountByPumpIdAndApprovalStatus(eq(PUMP_ID), any())).thenReturn(new BigDecimal("500"));

        AttentionItem approvals = pendingApprovals();

        assertThat(approvals.count()).isEqualTo(3);
        assertThat(approvals.amount()).isEqualByComparingTo("500.00");
        assertThat(approvals.reasonCode()).isEqualTo("ATTENTION_PENDING_APPROVAL_ITEMS");
        assertThat(approvals.reason()).isEqualTo("3 items waiting for your approval");
    }

    private AttentionItem pendingApprovals() {
        return service.itemsForPump(PUMP_ID, user(UserRole.OWNER)).stream()
                .filter(item -> item.type() == AttentionType.PENDING_APPROVALS)
                .findFirst().orElseThrow();
    }

    private static User user(UserRole role) {
        return User.builder().id(1L).role(role).fullName(role.name() + " name").build();
    }
}
