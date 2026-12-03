package com.ppms.adjustment;

import com.ppms.notification.NotificationDedupService;
import com.ppms.notification.NotificationType;
import com.ppms.pump.Nozzle;
import com.ppms.user.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class MeterAdjustmentRequestAlertTest {

    @Mock private NotificationDedupService dedupService;
    @InjectMocks private MeterAdjustmentRequestAlert meterAdjustmentRequestAlert;

    @Test
    void managersRequestNotifiesOncePerAdjustmentWithTheLitresDispensedAfterTheLastClose() {
        NozzleReadingAdjustment adjustment = NozzleReadingAdjustment.builder().id(60L).pumpId(4L).nozzleId(11L)
                .adjustmentType("RESET").fuelType("PETROL").previousReading(new BigDecimal("1000.000"))
                .oldMeterFinalReading(new BigDecimal("1012.500")).dispensedAfterLastClose(new BigDecimal("12.500"))
                .newReading(new BigDecimal("0.000")).build();

        meterAdjustmentRequestAlert.notifyRequested(adjustment, Nozzle.builder().id(11L).nozzleNumber(2).build(),
                User.builder().id(2L).fullName("Asha").build());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(dedupService).maybeInsert(eq(4L), eq(NotificationType.METER_ADJUSTMENT_REQUESTED),
                eq("METER_ADJUSTMENT_REQUESTED:adjustment:60"), eq("Meter Change to Approve"), message.capture(),
                params.capture());
        assertThat(message.getValue()).isEqualTo(
                "Asha asked to reset the meter of nozzle #2 (PETROL): 12.500 L dispensed after the last shift closed.");
        assertThat(params.getValue()).containsEntry("requestedByName", "Asha").containsEntry("nozzleNumber", 2)
                .containsEntry("adjustmentTypeCode", "RESET").containsEntry("oldMeterFinalReading", "1012.500")
                .containsEntry("dispensedAfterLastClose", "12.500").containsEntry("adjustmentId", 60L);
    }
}
