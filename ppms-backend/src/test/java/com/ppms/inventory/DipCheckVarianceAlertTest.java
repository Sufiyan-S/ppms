package com.ppms.inventory;

import com.ppms.notification.NotificationDedupService;
import com.ppms.notification.NotificationType;
import com.ppms.pump.UndergroundTank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DipCheckVarianceAlertTest {

    private static final long PUMP_ID = 4L;
    private static final long DIP_CHECK_ID = 50L;

    @Mock private NotificationDedupService dedupService;
    @InjectMocks private DipCheckVarianceAlert dipCheckVarianceAlert;

    private final UndergroundTank tank = UndergroundTank.builder().id(3L).tankIdentifier("T-1")
            .dipTolerance(new BigDecimal("20.000")).build();

    @Test
    void shortageBeyondTheToleranceNotifiesOncePerDipCheckWithTheTankAndTheLitres() {
        dipCheckVarianceAlert.notifyIfBeyondTolerance(check("969.5", "1000"), tank);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(dedupService).maybeInsert(eq(PUMP_ID), eq(NotificationType.DIP_CHECK_VARIANCE),
                eq("DIP_CHECK_VARIANCE:dipCheck:" + DIP_CHECK_ID), eq("Dip Check Variance"), message.capture(),
                params.capture());
        assertThat(message.getValue()).contains("'T-1'", "-30.500 L", "1000.000 L expected", "20 L tolerance");
        assertThat(params.getValue()).containsEntry("tankIdentifier", "T-1").containsEntry("variance", "-30.500")
                .containsEntry("expected", "1000.000").containsEntry("tolerance", "20")
                .containsEntry("dipCheckId", DIP_CHECK_ID);
    }

    @Test
    void surplusBeyondTheToleranceIsShownWithAPlus() {
        dipCheckVarianceAlert.notifyIfBeyondTolerance(check("1025", "1000"), tank);

        verify(dedupService).maybeInsert(eq(PUMP_ID), eq(NotificationType.DIP_CHECK_VARIANCE), anyString(),
                anyString(), contains("+25.000 L"), anyMap());
    }

    @Test
    void varianceAtTheToleranceIsQuiet() {
        dipCheckVarianceAlert.notifyIfBeyondTolerance(check("980", "1000"), tank);

        verify(dedupService, never()).maybeInsert(any(), any(), any(), any(), any(), any());
    }

    private static DipCheck check(String measured, String expected) {
        return DipCheck.builder().id(DIP_CHECK_ID).pumpId(PUMP_ID).tankId(3L)
                .measuredQuantity(new BigDecimal(measured)).systemStock(new BigDecimal(expected)).build();
    }
}
