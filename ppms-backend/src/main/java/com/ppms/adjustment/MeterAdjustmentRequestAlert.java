package com.ppms.adjustment;

import com.ppms.notification.NotificationDedupService;
import com.ppms.notification.NotificationType;
import com.ppms.pump.Nozzle;
import com.ppms.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Notifies the owner and admin that a manager asked for a meter reset or replacement they need to approve or reject,
 * with the litres the old meter counted after the last shift closed.
 */
@Service
@RequiredArgsConstructor
public class MeterAdjustmentRequestAlert {

    private final NotificationDedupService dedupService;

    public void notifyRequested(NozzleReadingAdjustment adjustment, Nozzle nozzle, User requestedBy) {
        boolean reset = NozzleAdjustmentSupportService.RESET.equals(adjustment.getAdjustmentType());
        String dispensed = adjustment.getDispensedAfterLastClose().toPlainString();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("requestedByName", requestedBy.getFullName());
        params.put("nozzleNumber", nozzle.getNozzleNumber());
        params.put("fuelTypeCode", adjustment.getFuelType());
        params.put("adjustmentTypeCode", adjustment.getAdjustmentType());
        params.put("oldMeterFinalReading", adjustment.getOldMeterFinalReading().toPlainString());
        params.put("newReading", adjustment.getNewReading().toPlainString());
        params.put("dispensedAfterLastClose", dispensed);
        params.put("adjustmentId", adjustment.getId());
        dedupService.maybeInsert(adjustment.getPumpId(), NotificationType.METER_ADJUSTMENT_REQUESTED,
                "METER_ADJUSTMENT_REQUESTED:adjustment:" + adjustment.getId(),
                "Meter Change to Approve",
                requestedBy.getFullName() + " asked to " + (reset ? "reset" : "replace") + " the meter of nozzle #"
                        + nozzle.getNozzleNumber() + " (" + adjustment.getFuelType() + "): " + dispensed
                        + " L dispensed after the last shift closed.",
                params);
    }
}
