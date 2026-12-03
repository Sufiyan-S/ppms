package com.ppms.adjustment;

import com.ppms.inventory.DipCheck;
import com.ppms.inventory.DipCheckRepository;
import com.ppms.pump.UndergroundTank;
import com.ppms.pump.UndergroundTankRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads the dip checks taken with meter adjustments, in two queries however many adjustments there are. */
@Service
@RequiredArgsConstructor
public class AdjustmentDipChecks {

    private final DipCheckRepository dipCheckRepository;
    private final UndergroundTankRepository tankRepository;

    /** Keyed by dip check id; adjustments recorded without a dip check have no entry. */
    public Map<Long, AdjustmentDipCheck> byDipCheckId(Collection<NozzleReadingAdjustment> adjustments) {
        Set<Long> dipCheckIds = adjustments.stream().map(NozzleReadingAdjustment::getDipCheckId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (dipCheckIds.isEmpty()) {
            return Map.of();
        }
        List<DipCheck> checks = dipCheckRepository.findAllById(dipCheckIds);
        Map<Long, UndergroundTank> tankById = tankRepository.findAllById(
                        checks.stream().map(DipCheck::getTankId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(UndergroundTank::getId, Function.identity()));
        return checks.stream().collect(Collectors.toMap(DipCheck::getId, check -> {
            UndergroundTank tank = tankById.get(check.getTankId());
            return new AdjustmentDipCheck(check.getId(), tank != null ? tank.getTankIdentifier() : null,
                    check.getMeasuredQuantity(), check.getSystemStock(),
                    check.getMeasuredQuantity().subtract(check.getSystemStock()).setScale(3, RoundingMode.HALF_UP),
                    tank != null ? tank.getDipTolerance() : null, check.getStatus().name());
        }));
    }
}
