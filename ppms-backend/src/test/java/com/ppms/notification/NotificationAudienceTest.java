package com.ppms.notification;

import com.ppms.user.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationAudienceTest {

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"OWNER", "ADMIN"})
    void ownersAndAdminsReceiveEveryType(UserRole role) {
        assertThat(NotificationAudience.typesVisibleTo(role)).containsExactlyInAnyOrder(NotificationType.values());
    }

    @Test
    void managersReceiveEveryTypeExceptTheLeakageRadarSummaryBalancePageSecurityAndOwnerChecksOnTheManager() {
        assertThat(NotificationAudience.typesVisibleTo(UserRole.MANAGER))
                .doesNotContain(NotificationType.LEAKAGE_RADAR_WEEKLY, NotificationType.CREDIT_PORTAL_LOCKED,
                        NotificationType.CREDIT_CLIENT_PHONE_CHANGED, NotificationType.METER_ADJUSTMENT_REQUESTED,
                        NotificationType.DIP_CHECK_VARIANCE)
                .hasSize(NotificationType.values().length - 5);
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"OPERATOR", "ACCOUNTANT"})
    void operatorsAndAccountantsReceiveOnlyStockAlerts(UserRole role) {
        assertThat(NotificationAudience.typesVisibleTo(role))
                .containsExactlyInAnyOrder(NotificationType.LOW_STOCK, NotificationType.ANCILLARY_LOW_STOCK);
    }

    @Test
    void operatorsNeverReceiveShiftIntegrityAlerts() {
        assertThat(NotificationAudience.typesVisibleTo(UserRole.OPERATOR)).doesNotContain(
                NotificationType.ZERO_SALE_SHIFT, NotificationType.AUTO_CLOSED_SHIFT, NotificationType.SHIFT_OVERDUE,
                NotificationType.PRICE_STALE, NotificationType.PRICE_CHANGE_OPEN_SHIFT, NotificationType.CALIBRATION_DUE,
                NotificationType.CALIBRATION_DUE_SOON, NotificationType.DOCUMENT_EXPIRING, NotificationType.SETTLEMENT_REMINDER,
                NotificationType.SHIFT_CASH_DISCREPANCY);
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"OPERATOR", "ACCOUNTANT", "MANAGER"})
    void onlyOwnersAndAdminsReceiveMeterAdjustmentRequestsAndDipCheckVariances(UserRole role) {
        assertThat(NotificationAudience.typesVisibleTo(role)).doesNotContain(
                NotificationType.METER_ADJUSTMENT_REQUESTED, NotificationType.DIP_CHECK_VARIANCE);
    }
}
