package com.ppms.shift;

import com.ppms.notification.NotificationDedupService;
import com.ppms.notification.NotificationType;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Notifies the owner, admin and manager when a shift is closed, back-filled or amended short or excess by more than
 * the pump's shift cash alert amount. A shift within the rounding allowance has no discrepancy and never notifies.
 */
@Service
@RequiredArgsConstructor
public class ShiftDiscrepancyAlert {

    private final PumpLocationRepository pumpLocationRepository;
    private final UserRepository userRepository;
    private final NotificationDedupService dedupService;

    public void notifyIfAboveAlertThreshold(Shift shift) {
        if (shift.getDiscrepancyType() == null || shift.getDiscrepancyAmount() == null) {
            return;
        }
        BigDecimal threshold = pumpLocationRepository.findById(shift.getPumpId())
                .map(PumpLocation::getShiftDiscrepancyAlertThreshold)
                .orElse(PumpLocation.DEFAULT_SHIFT_DISCREPANCY_ALERT_THRESHOLD);
        if (shift.getDiscrepancyAmount().compareTo(threshold) <= 0) {
            return;
        }
        String operatorName = userRepository.findById(shift.getOperatorId()).map(User::getFullName).orElse("Unknown");
        boolean isShort = shift.getDiscrepancyType() == DiscrepancyType.SHORT;
        String amount = shift.getDiscrepancyAmount().toPlainString();
        String shiftLabel = shift.getShiftName() == null
                ? "Shift #" + shift.getId()
                : "Shift '" + shift.getShiftName() + "' (#" + shift.getId() + ")";
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("operatorName", operatorName);
        params.put("shiftName", shift.getShiftName() == null ? "#" + shift.getId() : shift.getShiftName());
        params.put("shiftDate", String.valueOf(shift.getShiftDate()));
        params.put("discrepancyTypeCode", shift.getDiscrepancyType().name());
        params.put("amount", amount);
        params.put("shiftId", shift.getId());
        dedupService.maybeInsert(shift.getPumpId(), NotificationType.SHIFT_CASH_DISCREPANCY,
                "SHIFT_CASH_DISCREPANCY:shift:" + shift.getId(),
                isShort ? "Shift Cash Short" : "Shift Cash Excess",
                shiftLabel + " of " + operatorName + " on " + shift.getShiftDate() + " closed "
                        + (isShort ? "short" : "excess") + " by ₹" + amount + ".",
                params);
    }
}
