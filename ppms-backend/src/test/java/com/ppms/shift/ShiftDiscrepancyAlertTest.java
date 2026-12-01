package com.ppms.shift;

import com.ppms.notification.NotificationDedupService;
import com.ppms.notification.NotificationType;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShiftDiscrepancyAlertTest {

    private static final long PUMP_ID = 4L;
    private static final long SHIFT_ID = 30L;
    private static final long OPERATOR_ID = 7L;
    private static final LocalDate SHIFT_DATE = LocalDate.of(2026, 11, 28);

    @Mock private PumpLocationRepository pumpLocationRepository;
    @Mock private UserRepository userRepository;
    @Mock private NotificationDedupService dedupService;
    @InjectMocks private ShiftDiscrepancyAlert shiftDiscrepancyAlert;

    @Test
    void shortByMoreThanTheThresholdNotifiesOncePerShift() {
        givenPumpThreshold("10.00");
        when(userRepository.findById(OPERATOR_ID)).thenReturn(Optional.of(User.builder().id(OPERATOR_ID).fullName("Ravi").build()));

        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(shift(DiscrepancyType.SHORT, "10.01"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(dedupService).maybeInsert(eq(PUMP_ID), eq(NotificationType.SHIFT_CASH_DISCREPANCY),
                eq("SHIFT_CASH_DISCREPANCY:shift:" + SHIFT_ID), eq("Shift Cash Short"), message.capture(), params.capture());
        assertThat(message.getValue()).contains("Ravi", "Morning", "2026-11-28", "short by ₹10.01");
        assertThat(params.getValue()).containsEntry("operatorName", "Ravi").containsEntry("shiftName", "Morning")
                .containsEntry("shiftDate", "2026-11-28").containsEntry("discrepancyTypeCode", "SHORT")
                .containsEntry("amount", "10.01").containsEntry("shiftId", SHIFT_ID);
    }

    @Test
    void excessIsCalledExcess() {
        givenPumpThreshold("10.00");
        when(userRepository.findById(OPERATOR_ID)).thenReturn(Optional.of(User.builder().id(OPERATOR_ID).fullName("Ravi").build()));

        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(shift(DiscrepancyType.OVER, "250.00"));

        verify(dedupService).maybeInsert(eq(PUMP_ID), eq(NotificationType.SHIFT_CASH_DISCREPANCY), anyString(),
                eq("Shift Cash Excess"), contains("excess by ₹250.00"), anyMap());
    }

    @Test
    void differenceAtTheThresholdIsQuiet() {
        givenPumpThreshold("10.00");

        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(shift(DiscrepancyType.SHORT, "10.00"));

        verify(dedupService, never()).maybeInsert(any(), any(), any(), any(), any(), any());
    }

    @Test
    void zeroThresholdNotifiesAnyDiscrepancy() {
        givenPumpThreshold("0.00");
        when(userRepository.findById(OPERATOR_ID)).thenReturn(Optional.empty());

        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(shift(DiscrepancyType.OVER, "1.50"));

        verify(dedupService).maybeInsert(eq(PUMP_ID), eq(NotificationType.SHIFT_CASH_DISCREPANCY), anyString(), anyString(),
                contains("Unknown"), anyMap());
    }

    @Test
    void shiftWithinRoundingToleranceNeverNotifies() {
        Shift balanced = Shift.builder().id(SHIFT_ID).pumpId(PUMP_ID).operatorId(OPERATOR_ID)
                .status(ShiftStatus.CLOSED_BALANCED).roundingAdjustment(new BigDecimal("-0.80")).build();

        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(balanced);

        verifyNoInteractions(pumpLocationRepository, dedupService);
    }

    @Test
    void shiftWithoutANameIsNamedByItsNumber() {
        givenPumpThreshold("10.00");
        when(userRepository.findById(OPERATOR_ID)).thenReturn(Optional.of(User.builder().id(OPERATOR_ID).fullName("Ravi").build()));
        Shift unnamed = shift(DiscrepancyType.SHORT, "50.00");
        unnamed.setShiftName(null);

        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(unnamed);

        verify(dedupService).maybeInsert(eq(PUMP_ID), eq(NotificationType.SHIFT_CASH_DISCREPANCY), anyString(), anyString(),
                contains("Shift #30"), anyMap());
    }

    private void givenPumpThreshold(String threshold) {
        when(pumpLocationRepository.findById(PUMP_ID)).thenReturn(Optional.of(
                PumpLocation.builder().id(PUMP_ID).shiftDiscrepancyAlertThreshold(new BigDecimal(threshold)).build()));
    }

    private static Shift shift(DiscrepancyType type, String amount) {
        return Shift.builder().id(SHIFT_ID).pumpId(PUMP_ID).operatorId(OPERATOR_ID).shiftName("Morning").shiftDate(SHIFT_DATE)
                .status(ShiftStatus.CLOSED_DISCREPANCY_PENDING).discrepancyType(type).discrepancyAmount(new BigDecimal(amount))
                .build();
    }
}
