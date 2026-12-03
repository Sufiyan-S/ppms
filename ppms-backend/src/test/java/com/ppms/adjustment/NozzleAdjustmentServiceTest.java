package com.ppms.adjustment;

import com.ppms.audit.AuditService;
import com.ppms.common.exception.BusinessException;
import com.ppms.common.time.BusinessClock;
import com.ppms.dayclose.ClosedDayGuard;
import com.ppms.expense.ExpenseApprovalStatus;
import com.ppms.fuel.FuelType;
import com.ppms.inventory.DipCheckResponse;
import com.ppms.inventory.InventoryWorkflowService;
import com.ppms.inventory.RecordDipCheckRequest;
import com.ppms.pump.DispensaryUnitRepository;
import com.ppms.pump.Nozzle;
import com.ppms.pump.NozzleRepository;
import com.ppms.report.BalanceSheetStalenessService;
import com.ppms.shift.Shift;
import com.ppms.shift.ShiftRepository;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NozzleAdjustmentServiceTest {

    private static final long PUMP_ID = 4L;
    private static final long NOZZLE_ID = 11L;
    private static final long TANK_ID = 7L;
    private static final long ADJUSTMENT_ID = 60L;
    private static final long DIP_CHECK_ID = 80L;

    @Mock private NozzleReadingAdjustmentRepository adjustmentRepository;
    @Mock private NozzleRepository nozzleRepository;
    @Mock private DispensaryUnitRepository dispensaryUnitRepository;
    @Mock private ShiftRepository shiftRepository;
    @Mock private ClosedDayGuard closedDayGuard;
    @Mock private BusinessClock businessClock;
    @Mock private BalanceSheetStalenessService balanceSheetStalenessService;
    @Mock private AuditService auditService;
    @Mock private InventoryWorkflowService inventoryWorkflowService;
    @Mock private MeterAdjustmentRequestAlert meterAdjustmentRequestAlert;

    private NozzleAdjustmentService adjustmentService;
    private final User owner = User.builder().id(1L).role(UserRole.OWNER).build();
    private final User manager = User.builder().id(2L).role(UserRole.MANAGER).fullName("Manager").build();

    @BeforeEach
    void createService() {
        NozzleAdjustmentSupportService supportService =
                new NozzleAdjustmentSupportService(nozzleRepository, dispensaryUnitRepository, shiftRepository);
        adjustmentService = new NozzleAdjustmentService(adjustmentRepository, null, supportService, businessClock, null,
                null, null, balanceSheetStalenessService, closedDayGuard, auditService, inventoryWorkflowService, null,
                meterAdjustmentRequestAlert);
    }

    @Test
    void meterCannotBeAdjustedWhileAShiftRunsOnTheNozzle() {
        givenNozzleAt("1000.000");
        when(shiftRepository.findOpenShiftByNozzle(NOZZLE_ID)).thenReturn(Optional.of(Shift.builder().id(30L).build()));

        assertRecordRefused(owner, reset("1000.000"), "METER_ADJUSTMENT_SHIFT_RUNNING");
    }

    @Test
    void secondRequestIsRefusedWhileOneWaitsForApproval() {
        givenNozzleAt("1000.000");
        when(adjustmentRepository.existsByNozzleIdAndStatus(NOZZLE_ID, MeterAdjustmentStatus.PENDING_APPROVAL)).thenReturn(true);

        assertRecordRefused(manager, reset("1000.000"), "METER_ADJUSTMENT_ALREADY_PENDING");
    }

    @Test
    void customReadingIsNoLongerAcceptedForNewAdjustments() {
        givenNozzleAt("1000.000");
        RecordAdjustmentRequest request = reset("1000.000");
        request.setAdjustmentType("CUSTOM_READING");

        assertRecordRefused(owner, request, "ADJUSTMENT_TYPE_INVALID");
    }

    @Test
    void dipCheckOfAnotherTankIsRefused() {
        givenNozzleAt("1000.000");
        RecordAdjustmentRequest request = reset("1000.000");
        request.getDipCheck().setTankId(TANK_ID + 1);

        assertRecordRefused(manager, request, "METER_ADJUSTMENT_DIP_WRONG_TANK");
    }

    @Test
    void nozzleWithoutATankCannotBeAdjustedSinceItsTankCannotBeDipped() {
        when(nozzleRepository.findByIdForUpdate(NOZZLE_ID)).thenReturn(Optional.of(Nozzle.builder().id(NOZZLE_ID).duId(3L)
                .fuelType(FuelType.PETROL).lastReading(new BigDecimal("1000.000")).build()));

        assertRecordRefused(owner, reset("1000.000"), "METER_ADJUSTMENT_NO_TANK");
    }

    @Test
    void oldMetersFinalReadingBelowTheLastReadingIsRefused() {
        givenNozzleAt("1000.000");

        assertThatThrownBy(() -> adjustmentService.recordReadingAdjustment(PUMP_ID, NOZZLE_ID, reset("999.000"), owner))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("METER_ADJUSTMENT_FINAL_BELOW_LAST_READING");
                    assertThat(refused.getParams()).containsEntry("lastReading", "1000.000")
                            .containsEntry("finalReading", "999.000");
                });
        verifyNoInteractions(inventoryWorkflowService);
    }

    @Test
    void oldMeterThatRolledOverItsMaximumCountsTheLitresAcrossTheRollover() {
        Nozzle nozzle = givenNozzleAt("995.000");
        nozzle.setMaxMeterValue(new BigDecimal("1000.000"));
        givenDipCheckRecorded();
        givenSaveAssignsId();

        NozzleReadingAdjustment saved = adjustmentService.recordReadingAdjustment(PUMP_ID, NOZZLE_ID, reset("5.000"), manager);

        assertThat(saved.getDispensedAfterLastClose()).isEqualByComparingTo("10.001");
    }

    @Test
    void newMetersStartReadingMustBeBelowItsMaximum() {
        givenNozzleAt("1000.000");
        RecordAdjustmentRequest request = replaced("1000.000", "100", "50");

        assertRecordRefused(owner, request, "METER_ADJUSTMENT_START_NOT_BELOW_MAX");
    }

    @Test
    void managersResetWaitsForApprovalWithItsDipCheckAndTheLitresDispensedAfterTheLastClose() {
        Nozzle nozzle = givenNozzleAt("1000.000");
        givenDipCheckRecorded();
        givenSaveAssignsId();

        NozzleReadingAdjustment saved = adjustmentService.recordReadingAdjustment(PUMP_ID, NOZZLE_ID, reset("1025.000"), manager);

        assertThat(saved.getStatus()).isEqualTo(MeterAdjustmentStatus.PENDING_APPROVAL);
        assertThat(saved.getNewReading()).isEqualByComparingTo("0");
        assertThat(saved.getOldMeterFinalReading()).isEqualByComparingTo("1025.000");
        assertThat(saved.getDispensedAfterLastClose()).isEqualByComparingTo("25.000");
        assertThat(saved.getDipCheckId()).isEqualTo(DIP_CHECK_ID);
        assertThat(nozzle.getLastReading()).isEqualByComparingTo("1000.000");
        verify(inventoryWorkflowService).recordDipCheck(eq(PUMP_ID), any(RecordDipCheckRequest.class), eq(manager));
        verify(meterAdjustmentRequestAlert).notifyRequested(saved, nozzle, manager);
    }

    @Test
    void ownersReplacementSetsTheNewStartAndMaximumThenRecordsTheDipCheck() {
        Nozzle nozzle = givenNozzleAt("1000.000");
        givenDipCheckRecorded();
        givenSaveAssignsId();
        when(businessClock.today()).thenReturn(LocalDate.of(2026, 12, 3));

        NozzleReadingAdjustment saved = adjustmentService.recordReadingAdjustment(PUMP_ID, NOZZLE_ID,
                replaced("1000.000", "500", "999999.999"), owner);

        assertThat(saved.getStatus()).isEqualTo(MeterAdjustmentStatus.APPLIED);
        assertThat(saved.getDispensedAfterLastClose()).isEqualByComparingTo("0");
        assertThat(nozzle.getLastReading()).isEqualByComparingTo("500.000");
        assertThat(nozzle.getMaxMeterValue()).isEqualByComparingTo("999999.999");
        InOrder order = inOrder(balanceSheetStalenessService, inventoryWorkflowService);
        order.verify(balanceSheetStalenessService).markDaySheetsStale(eq(PUMP_ID), anyList(), any());
        order.verify(inventoryWorkflowService).recordDipCheck(eq(PUMP_ID), any(RecordDipCheckRequest.class), eq(owner));
        verifyNoInteractions(meterAdjustmentRequestAlert);
    }

    @Test
    void adjustmentAlreadyDecidedCannotBeDecidedAgain() {
        givenRequest(MeterAdjustmentStatus.REJECTED);

        assertReviewRefused("METER_ADJUSTMENT_NOT_PENDING");
    }

    @Test
    void approvalIsRefusedOnceTheNozzlesReadingHasMoved() {
        givenRequest(MeterAdjustmentStatus.PENDING_APPROVAL);
        givenNozzleAt("1010.000");

        assertThatThrownBy(() -> adjustmentService.review(PUMP_ID, ADJUSTMENT_ID, ExpenseApprovalStatus.APPROVED, null, owner))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("METER_ADJUSTMENT_READING_MOVED");
                    assertThat(refused.getParams()).containsEntry("currentReading", "1010.000");
                });
    }

    private Nozzle givenNozzleAt(String reading) {
        Nozzle nozzle = Nozzle.builder().id(NOZZLE_ID).duId(3L).tankId(TANK_ID).nozzleNumber(2)
                .fuelType(FuelType.PETROL).lastReading(new BigDecimal(reading)).build();
        when(nozzleRepository.findByIdForUpdate(NOZZLE_ID)).thenReturn(Optional.of(nozzle));
        return nozzle;
    }

    private void givenDipCheckRecorded() {
        when(inventoryWorkflowService.recordDipCheck(eq(PUMP_ID), any(RecordDipCheckRequest.class), any(User.class)))
                .thenReturn(DipCheckResponse.builder().id(DIP_CHECK_ID).build());
    }

    private void givenSaveAssignsId() {
        when(adjustmentRepository.save(any(NozzleReadingAdjustment.class))).thenAnswer(invocation -> {
            NozzleReadingAdjustment adjustment = invocation.getArgument(0);
            adjustment.setId(ADJUSTMENT_ID);
            return adjustment;
        });
    }

    private void givenRequest(MeterAdjustmentStatus status) {
        when(adjustmentRepository.findByIdForUpdate(ADJUSTMENT_ID)).thenReturn(Optional.of(NozzleReadingAdjustment.builder()
                .id(ADJUSTMENT_ID).pumpId(PUMP_ID).nozzleId(NOZZLE_ID).previousReading(new BigDecimal("1000.000"))
                .newReading(BigDecimal.ZERO).status(status).build()));
    }

    private static RecordAdjustmentRequest reset(String oldMeterFinalReading) {
        RecordDipCheckRequest dipCheck = new RecordDipCheckRequest();
        dipCheck.setTankId(TANK_ID);
        dipCheck.setMeasuredQuantity(new BigDecimal("4000"));
        RecordAdjustmentRequest request = new RecordAdjustmentRequest();
        request.setAdjustmentType("RESET");
        request.setOldMeterFinalReading(new BigDecimal(oldMeterFinalReading));
        request.setReason("Repair");
        request.setDipCheck(dipCheck);
        return request;
    }

    private static RecordAdjustmentRequest replaced(String oldMeterFinalReading, String newStart, String newMax) {
        RecordAdjustmentRequest request = reset(oldMeterFinalReading);
        request.setAdjustmentType("METER_REPLACED");
        request.setNewMeterStartReading(new BigDecimal(newStart));
        request.setNewMeterMaxValue(new BigDecimal(newMax));
        return request;
    }

    private void assertRecordRefused(User user, RecordAdjustmentRequest request, String code) {
        assertThatThrownBy(() -> adjustmentService.recordReadingAdjustment(PUMP_ID, NOZZLE_ID, request, user))
                .isInstanceOfSatisfying(BusinessException.class, refused -> assertThat(refused.getCode()).isEqualTo(code));
        verify(adjustmentRepository, never()).save(any());
        verifyNoInteractions(inventoryWorkflowService);
    }

    private void assertReviewRefused(String code) {
        assertThatThrownBy(() -> adjustmentService.review(PUMP_ID, ADJUSTMENT_ID, ExpenseApprovalStatus.APPROVED, null, owner))
                .isInstanceOfSatisfying(BusinessException.class, refused -> assertThat(refused.getCode()).isEqualTo(code));
    }
}
