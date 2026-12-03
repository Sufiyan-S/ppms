package com.ppms.adjustment;

import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.pump.DispensaryUnitRepository;
import com.ppms.pump.Nozzle;
import com.ppms.pump.NozzleRepository;
import com.ppms.shift.MeterRollover;
import com.ppms.shift.ShiftRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class NozzleAdjustmentSupportService {

    public static final String RESET = "RESET";
    public static final String METER_REPLACED = "METER_REPLACED";

    private final NozzleRepository nozzleRepository;
    private final DispensaryUnitRepository dispensaryUnitRepository;
    private final ShiftRepository shiftRepository;

    /**
     * Locks the nozzle row and checks no shift is running on it, in the caller's transaction, so neither a second
     * adjustment nor a shift's start reading can see the reading half-moved.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Nozzle requireAdjustableNozzle(Long pumpId, Long nozzleId) {
        Nozzle nozzle = nozzleRepository.findByIdForUpdate(nozzleId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.NOZZLE, "Nozzle not found"));
        dispensaryUnitRepository.findById(nozzle.getDuId()).ifPresent(du -> {
            if (!du.getPumpId().equals(pumpId)) {
                throw new ResourceNotFoundException(EntityType.NOZZLE, "Nozzle not found");
            }
        });
        shiftRepository.findOpenShiftByNozzle(nozzleId).ifPresent(shift -> {
            throw new BusinessException(ErrorCodes.METER_ADJUSTMENT_SHIFT_RUNNING, Map.of(),
                    "Cannot adjust the meter reading — an active shift is running on this nozzle. Close the shift first.");
        });
        return nozzle;
    }

    /** Validates that a nozzle belongs to the given pump — used for read paths. */
    public Nozzle requireNozzleForPump(Long pumpId, Long nozzleId) {
        Nozzle nozzle = nozzleRepository.findById(nozzleId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.NOZZLE, "Nozzle not found"));
        dispensaryUnitRepository.findById(nozzle.getDuId()).ifPresent(du -> {
            if (!du.getPumpId().equals(pumpId)) {
                throw new ResourceNotFoundException(EntityType.NOZZLE, "Nozzle not found");
            }
        });
        return nozzle;
    }

    /** New adjustments are a reset to zero or a replaced meter; CUSTOM_READING remains only on older history rows. */
    public String validateAdjustmentType(String adjustmentType) {
        String normalized = adjustmentType.toUpperCase();
        if (!normalized.equals(RESET) && !normalized.equals(METER_REPLACED)) {
            throw new BusinessException(ErrorCodes.ADJUSTMENT_TYPE_INVALID,
                    Map.of(),
                    "adjustmentType must be RESET or METER_REPLACED");
        }
        return normalized;
    }

    /** The reading the nozzle's next shift starts from: 0 after a reset, the new meter's start after a replacement. */
    public BigDecimal resolveNewReading(String adjustmentType, BigDecimal newMeterStartReading) {
        if (RESET.equals(adjustmentType)) {
            return BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP);
        }
        if (newMeterStartReading == null) {
            throw new BusinessException(ErrorCodes.NEW_READING_REQUIRED,
                    Map.of(),
                    "newMeterStartReading is required when the meter is replaced");
        }
        if (newMeterStartReading.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCodes.NEW_READING_NEGATIVE, Map.of(), "newMeterStartReading cannot be negative");
        }
        return newMeterStartReading.setScale(3, RoundingMode.HALF_UP);
    }

    /**
     * Litres the old meter counted after the last shift on the nozzle closed: from the nozzle's last reading to the old
     * meter's final reading. A final reading below the last reading is refused unless the meter rolled over its maximum.
     */
    public BigDecimal dispensedAfterLastClose(Nozzle nozzle, BigDecimal oldMeterFinalReading) {
        BigDecimal lastReading = nozzle.getLastReading();
        BigDecimal maxMeter = nozzle.getMaxMeterValue();
        if (oldMeterFinalReading.compareTo(maxMeter) > 0) {
            throw new BusinessException(ErrorCodes.METER_READING_ABOVE_MAXIMUM,
                    Map.of("meterReading", oldMeterFinalReading.toPlainString(),
                            "nozzleNumber", nozzle.getNozzleNumber(),
                            "maxMeterValue", maxMeter.toPlainString()),
                    "Meter reading " + oldMeterFinalReading.toPlainString() + " exceeds the maximum meter value of "
                            + maxMeter.toPlainString() + ". Please verify the meter reading.");
        }
        if (oldMeterFinalReading.compareTo(lastReading) < 0
                && !MeterRollover.canRollOver(lastReading, oldMeterFinalReading, maxMeter)) {
            throw new BusinessException(ErrorCodes.METER_ADJUSTMENT_FINAL_BELOW_LAST_READING,
                    Map.of("finalReading", oldMeterFinalReading.toPlainString(),
                            "lastReading", lastReading.toPlainString()),
                    "The old meter's final reading " + oldMeterFinalReading.toPlainString()
                            + " is below the nozzle's last reading " + lastReading.toPlainString()
                            + ". Check the reading on the old meter.");
        }
        return MeterRollover.unitsBetween(lastReading, oldMeterFinalReading, maxMeter);
    }

    /** The meter counts up to its maximum, so the next shift's start reading has to be below it. */
    public void requireStartBelowMax(BigDecimal startReading, BigDecimal maxMeterValue) {
        if (startReading.compareTo(maxMeterValue) >= 0) {
            throw new BusinessException(ErrorCodes.METER_ADJUSTMENT_START_NOT_BELOW_MAX,
                    Map.of("startReading", startReading.toPlainString(), "maxMeterValue", maxMeterValue.toPlainString()),
                    "The new meter's start reading " + startReading.toPlainString()
                            + " must be below its maximum value " + maxMeterValue.toPlainString() + ".");
        }
    }

    public Nozzle saveNozzle(Nozzle nozzle) {
        return nozzleRepository.save(nozzle);
    }
}
