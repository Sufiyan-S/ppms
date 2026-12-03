package com.ppms.inventory;

import com.ppms.notification.NotificationDedupService;
import com.ppms.notification.NotificationType;
import com.ppms.pump.UndergroundTank;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Notifies the owner and admin when a dip check finds the tank further from its expected stock than the tank's dip
 * tolerance. The check is saved and the stock corrected either way; the alert never blocks it.
 */
@Service
@RequiredArgsConstructor
public class DipCheckVarianceAlert {

    private final NotificationDedupService dedupService;

    public void notifyIfBeyondTolerance(DipCheck check, UndergroundTank tank) {
        BigDecimal variance = check.getMeasuredQuantity().subtract(check.getSystemStock()).setScale(3, RoundingMode.HALF_UP);
        if (variance.abs().compareTo(tank.getDipTolerance()) <= 0) {
            return;
        }
        String varianceText = (variance.signum() > 0 ? "+" : "") + variance.toPlainString();
        String expected = check.getSystemStock().setScale(3, RoundingMode.HALF_UP).toPlainString();
        String tolerance = tank.getDipTolerance().stripTrailingZeros().toPlainString();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tankIdentifier", tank.getTankIdentifier());
        params.put("variance", varianceText);
        params.put("measured", check.getMeasuredQuantity().setScale(3, RoundingMode.HALF_UP).toPlainString());
        params.put("expected", expected);
        params.put("tolerance", tolerance);
        params.put("dipCheckId", check.getId());
        dedupService.maybeInsert(check.getPumpId(), NotificationType.DIP_CHECK_VARIANCE,
                "DIP_CHECK_VARIANCE:dipCheck:" + check.getId(),
                "Dip Check Variance",
                "Dip check of tank '" + tank.getTankIdentifier() + "' found " + varianceText + " L against the "
                        + expected + " L expected, beyond the " + tolerance + " L tolerance.",
                params);
    }
}
