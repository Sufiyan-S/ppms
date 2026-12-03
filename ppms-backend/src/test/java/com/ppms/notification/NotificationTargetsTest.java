package com.ppms.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTargetsTest {

    @Test
    void pageLevelAlertsOpenTheirPage() {
        assertThat(NotificationTargets.targetOf(NotificationType.SETTLEMENT_REMINDER, "SETTLEMENT_REMINDER:UPI:3:2026-11-20"))
                .isEqualTo(new NotificationTarget("/dashboard/settlements", Map.of()));
        assertThat(NotificationTargets.targetOf(NotificationType.LOW_STOCK, "LOW_STOCK:tank:4:2026-11-20"))
                .isEqualTo(new NotificationTarget("/dashboard/inventory", Map.of()));
        assertThat(NotificationTargets.targetOf(NotificationType.CALIBRATION_DUE, "CALIBRATION_DUE:nozzle:2:2026-11-20").route())
                .isEqualTo("/dashboard/calibration");
        assertThat(NotificationTargets.targetOf(NotificationType.CALIBRATION_DUE_SOON, "CALIBRATION_DUE_SOON:nozzle:2:2026-11-27").route())
                .isEqualTo("/dashboard/calibration");
        assertThat(NotificationTargets.targetOf(NotificationType.DOCUMENT_EXPIRING, "DOCUMENT_EXPIRING:doc:9:2026-12-01:SOON").route())
                .isEqualTo("/dashboard/documents");
        assertThat(NotificationTargets.targetOf(NotificationType.ANCILLARY_LOW_STOCK, "ANCILLARY_LOW_STOCK:product:5:2026-11-20").route())
                .isEqualTo("/dashboard/ancillary");
        assertThat(NotificationTargets.targetOf(NotificationType.DIP_CHECK_VARIANCE, "DIP_CHECK_VARIANCE:dipCheck:8"))
                .isEqualTo(new NotificationTarget("/dashboard/inventory", Map.of()));
    }

    @Test
    void meterAdjustmentRequestOpensTheApprovals() {
        assertThat(NotificationTargets.targetOf(NotificationType.METER_ADJUSTMENT_REQUESTED,
                "METER_ADJUSTMENT_REQUESTED:adjustment:60"))
                .isEqualTo(new NotificationTarget("/dashboard/approvals", Map.of()));
    }

    @Test
    void stalePricesOpenThePricesSectionOfSetup() {
        assertThat(NotificationTargets.targetOf(NotificationType.PRICE_STALE, "PRICE_STALE:2026-11-20"))
                .isEqualTo(new NotificationTarget("/dashboard/setup", Map.of("section", "prices")));
    }

    @ParameterizedTest
    @EnumSource(value = NotificationType.class, names = {"ZERO_SALE_SHIFT", "AUTO_CLOSED_SHIFT", "SHIFT_OVERDUE", "SHIFT_CASH_DISCREPANCY"})
    void shiftAlertsOpenTheShiftNamedInTheirKey(NotificationType type) {
        assertThat(NotificationTargets.targetOf(type, type + ":shift:123"))
                .isEqualTo(new NotificationTarget("/dashboard/shifts", Map.of("shift", "123")));
    }

    @Test
    void shiftAlertWithoutAShiftIdOpensTheShiftsPage() {
        assertThat(NotificationTargets.targetOf(NotificationType.PRICE_CHANGE_OPEN_SHIFT, "PRICE_CHANGE_OPEN_SHIFT:2026-11-20:3"))
                .isEqualTo(new NotificationTarget("/dashboard/shifts", Map.of()));
        assertThat(NotificationTargets.targetOf(NotificationType.SHIFT_OVERDUE, null))
                .isEqualTo(new NotificationTarget("/dashboard/shifts", Map.of()));
    }

    @ParameterizedTest
    @EnumSource(value = NotificationType.class, names = {"DAY_CLOSED", "DAY_REOPENED", "DAY_CLOSE_COMMENT"})
    void dayCloseAlertsOpenTheDayNamedInTheirKey(NotificationType type) {
        assertThat(NotificationTargets.targetOf(type, type + ":date:2026-11-26:7"))
                .isEqualTo(new NotificationTarget("/dashboard/day-close", Map.of("date", "2026-11-26")));
        assertThat(NotificationTargets.targetOf(type, null))
                .isEqualTo(new NotificationTarget("/dashboard/day-close", Map.of()));
    }

    @ParameterizedTest
    @EnumSource(value = NotificationType.class, names = {"CREDIT_REMINDERS_DUE", "CREDIT_HOLD_PLACED", "CREDIT_PROMISE_MISSED"})
    void creditCollectionAlertsOpenTheCollectionsTab(NotificationType type) {
        assertThat(NotificationTargets.targetOf(type, type + ":client:40:2026-10-09"))
                .isEqualTo(new NotificationTarget("/dashboard/credit", Map.of("tab", "collections")));
    }

    @Test
    void reversedPaymentOpensTheClientsLedger() {
        assertThat(NotificationTargets.targetOf(NotificationType.CREDIT_PAYMENT_REVERSED,
                "CREDIT_PAYMENT_REVERSED:client:40:payment:9"))
                .isEqualTo(new NotificationTarget("/dashboard/credit/40", Map.of()));
    }

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void everyTypeHasATargetInsideTheDashboard(NotificationType type) {
        assertThat(NotificationTargets.targetOf(type, type + ":test").route()).startsWith("/dashboard/");
    }
}
