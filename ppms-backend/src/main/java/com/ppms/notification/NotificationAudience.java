package com.ppms.notification;

import com.ppms.user.UserRole;

import java.util.EnumSet;
import java.util.Set;

/**
 * Which notification types each role receives.
 *
 * Owners and admins receive every alert. Managers receive every alert except the weekly leakage radar summary,
 * which can be about them, the credit balance-page security alerts, and the meter adjustment requests and dip check
 * variances that the owner checks on the manager. Operators and accountants only receive stock alerts: the other types are shift-integrity or management alerts (zero-sale and force-closed shifts,
 * overdue shifts, prices, calibration, documents, settlements) that they cannot act on, and some of them are
 * about the operator who would otherwise be able to see and dismiss them.
 */
public final class NotificationAudience {

    private static final Set<NotificationType> STOCK_ALERTS =
            EnumSet.of(NotificationType.LOW_STOCK, NotificationType.ANCILLARY_LOW_STOCK);

    private NotificationAudience() {
    }

    public static Set<NotificationType> typesVisibleTo(UserRole role) {
        return switch (role) {
            case OPERATOR, ACCOUNTANT -> STOCK_ALERTS;
            case MANAGER -> EnumSet.complementOf(EnumSet.of(NotificationType.LEAKAGE_RADAR_WEEKLY,
                    NotificationType.CREDIT_PORTAL_LOCKED, NotificationType.CREDIT_CLIENT_PHONE_CHANGED,
                    NotificationType.METER_ADJUSTMENT_REQUESTED, NotificationType.DIP_CHECK_VARIANCE));
            default -> EnumSet.allOf(NotificationType.class);
        };
    }
}
