package com.ppms.pump;

import com.ppms.audit.AuditAction;
import com.ppms.audit.AuditService;
import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.credit.CreditClientRepository;
import com.ppms.inventory.TankerDeliveryRepository;
import com.ppms.invoice.GstFields;
import com.ppms.shift.ShiftRepository;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import com.ppms.user.UserRole;
import com.ppms.user.UserStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class PumpService {

    private static final BigDecimal MAX_RECEIPT_TOLERANCE_PERCENT = new BigDecimal("5");
    private static final BigDecimal MAX_TEST_VOLUME_LITRES = new BigDecimal("100");
    private static final BigDecimal MAX_TEST_LITRES_LIMIT = new BigDecimal("1000");
    private static final BigDecimal MAX_DENSITY_TOLERANCE = new BigDecimal("50");
    private static final BigDecimal MAX_SAFE_COUNT_TOLERANCE = new BigDecimal("10000");
    private static final BigDecimal MAX_ROUNDING_TOLERANCE = new BigDecimal("100");
    private static final BigDecimal MAX_SHIFT_DISCREPANCY_ALERT_THRESHOLD = new BigDecimal("10000");
    private static final int MAX_EARLY_START_GRACE_MINUTES = 120;
    private static final String HAS_DATA_MESSAGE =
            "This pump has recorded data and cannot be deleted. Ask the Super Admin to suspend it instead.";

    private final PumpLocationRepository pumpLocationRepository;
    private final DispensaryUnitRepository duRepository;
    private final NozzleRepository nozzleRepository;
    private final UndergroundTankRepository tankRepository;
    private final ShiftRepository shiftRepository;
    private final UserRepository userRepository;
    private final CreditClientRepository creditClientRepository;
    private final TankerDeliveryRepository tankerDeliveryRepository;
    private final AuditService auditService;
    private final DispensaryUnitService dispensaryUnitService;

    /** An owner sees every enabled pump they own; staff see the one pump they are assigned to. */
    @Transactional(readOnly = true)
    public List<PumpResponse> getMyPumps(User currentUser) {
        return findMyPumps(currentUser).stream()
                .map(this::toPumpResponse)
                .toList();
    }

    /** The pumps behind {@link #getMyPumps}, without their dispensers and nozzles. */
    @Transactional(readOnly = true)
    public List<PumpLocation> findMyPumps(User currentUser) {
        if (currentUser.getRole() == UserRole.OWNER) {
            return pumpLocationRepository.findByOwnerIdAndEnabledTrue(currentUser.getId());
        }
        if (currentUser.getAssignedPumpId() != null) {
            return pumpLocationRepository.findById(currentUser.getAssignedPumpId())
                    .filter(PumpLocation::isEnabled)
                    .map(List::of)
                    .orElse(List.of());
        }
        return List.of();
    }

    @Transactional
    public PumpResponse createPump(CreatePumpRequest request, User currentUser) {

        if (pumpLocationRepository.existsByOwnerIdAndName(currentUser.getId(), request.getName())) {
            throw new BusinessException(ErrorCodes.PUMP_NAME_TAKEN, Map.of("pumpName", request.getName()),
                    "A pump named '" + request.getName() + "' already exists. Please use a different name.");
        }

        PumpLocation pump = PumpLocation.builder()
                .ownerId(currentUser.getId())
                .name(request.getName())
                .address(request.getAddress())
                .maxDuCount(request.getMaxDuCount())
                .build();

        pump = pumpLocationRepository.save(pump);

        auditService.log(pump.getId(), AuditAction.PUMP_CREATED,
                "PumpLocation", pump.getId().toString(),
                "Pump created: " + pump.getName() + " (ownerId=" + pump.getOwnerId() + ")",
                currentUser);

        return toPumpResponse(pump);
    }

    /** The limit can never drop below the number of DUs already configured. */
    @Transactional
    public PumpResponse updateMaxDuCount(Long pumpId, int maxDuCount, User currentUser) {

        PumpLocation pump = pumpLocationRepository.findById(pumpId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.PUMP, "Pump not found"));

        long currentDuCount = duRepository.countByPumpId(pumpId);
        if (maxDuCount < currentDuCount) {
            throw new BusinessException(ErrorCodes.MAX_DU_COUNT_BELOW_CONFIGURED,
                    Map.of("maxDuCount", maxDuCount, "currentDuCount", currentDuCount),
                    "Cannot set max DUs to " + maxDuCount +
                    " — the pump already has " + currentDuCount + " DUs configured. " +
                    "The new limit must be at least " + currentDuCount + ".");
        }

        pump.setMaxDuCount(maxDuCount);
        pumpLocationRepository.save(pump);

        log.info("Max DU count for pump {} updated to {} by user={}", pumpId, maxDuCount, currentUser.getId());

        return toPumpResponse(pump);
    }

    /**
     * A missing value is left as it is; an empty GST value clears it. An escalation threshold of zero sends every
     * discrepancy to the owner, and a changed threshold re-decides which pending discrepancies need the owner.
     */
    @Transactional
    public PumpResponse updatePumpSettings(Long pumpId, UpdatePumpSettingsRequest request, User currentUser) {

        PumpLocation pump = pumpLocationRepository.findById(pumpId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.PUMP, "Pump not found"));

        if (request.discrepancyEscalationThreshold() != null) {
            if (request.discrepancyEscalationThreshold().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException(ErrorCodes.DISCREPANCY_THRESHOLD_NEGATIVE, Map.of(),
                        "Discrepancy escalation threshold cannot be negative.");
            }
            BigDecimal threshold = request.discrepancyEscalationThreshold().setScale(2, RoundingMode.HALF_UP);
            if (threshold.compareTo(pump.getDiscrepancyEscalationThreshold()) != 0) {
                pump.setDiscrepancyEscalationThreshold(threshold);
                int moved = shiftRepository.reEscalatePendingDiscrepancies(pumpId, threshold);
                log.info("Pump {} escalation threshold changed to {}: {} pending discrepancies re-escalated", pumpId,
                        threshold, moved);
            }
        }
        if (request.earlyStartGraceMinutes() != null) {
            pump.setEarlyStartGraceMinutes(validEarlyStartGrace(request.earlyStartGraceMinutes()));
        }
        if (request.roundingTolerance() != null) {
            pump.setRoundingTolerance(validRoundingTolerance(request.roundingTolerance()));
        }
        if (request.shiftDiscrepancyAlertThreshold() != null) {
            pump.setShiftDiscrepancyAlertThreshold(validShiftDiscrepancyAlertThreshold(request.shiftDiscrepancyAlertThreshold()));
        }
        if (request.testVolumeLitres() != null) {
            pump.setTestVolumeLitres(validTestLitres(request.testVolumeLitres(), MAX_TEST_VOLUME_LITRES,
                    ErrorCodes.TEST_VOLUME_OUT_OF_RANGE, "Test volume"));
        }
        if (request.maxTestLitresPerNozzle() != null) {
            pump.setMaxTestLitresPerNozzle(validTestLitres(request.maxTestLitresPerNozzle(), MAX_TEST_LITRES_LIMIT,
                    ErrorCodes.MAX_TEST_LITRES_OUT_OF_RANGE, "Test litres limit"));
        }
        if (request.blindCashCount() != null) {
            pump.setBlindCashCount(request.blindCashCount());
        }

        if (request.expenseApprovalThreshold() != null) {
            if (request.expenseApprovalThreshold().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException(ErrorCodes.EXPENSE_APPROVAL_THRESHOLD_NEGATIVE, Map.of(),
                        "Expense approval threshold cannot be negative.");
            }
            pump.setExpenseApprovalThreshold(
                    request.expenseApprovalThreshold().compareTo(BigDecimal.ZERO) == 0
                    ? null
                    : request.expenseApprovalThreshold().setScale(2, RoundingMode.HALF_UP));
        }

        if (request.gstin() != null) {
            pump.setGstin(GstFields.normaliseGstin(request.gstin()));
        }
        if (request.legalName() != null) {
            pump.setLegalName(GstFields.trimmedOrNull(request.legalName()));
        }
        if (request.stateName() != null) {
            pump.setStateName(GstFields.trimmedOrNull(request.stateName()));
        }
        if (request.invoicePrefix() != null) {
            pump.setInvoicePrefix(GstFields.normaliseInvoicePrefix(request.invoicePrefix()));
        }
        if (request.receiptTolerancePercent() != null) {
            pump.setReceiptTolerancePercent(validReceiptTolerance(request.receiptTolerancePercent()));
        }
        if (request.densityTolerance() != null) {
            pump.setDensityTolerance(validDensityTolerance(request.densityTolerance()));
        }
        if (request.safeCountTolerance() != null) {
            pump.setSafeCountTolerance(validSafeCountTolerance(request.safeCountTolerance()));
        }
        if (request.safeCountCutoffTime() != null) {
            pump.setSafeCountCutoffTime(request.safeCountCutoffTime().truncatedTo(ChronoUnit.MINUTES));
        }

        pumpLocationRepository.save(pump);
        log.info("Pump {} settings updated by user={}: escalationThreshold={}, expenseApprovalThreshold={}, "
                        + "receiptTolerancePercent={}, densityTolerance={}, safeCountTolerance={}, safeCountCutoffTime={}, "
                        + "earlyStartGraceMinutes={}, roundingTolerance={}, testVolumeLitres={}, maxTestLitresPerNozzle={}, "
                        + "blindCashCount={}, shiftDiscrepancyAlertThreshold={}",
                pumpId, currentUser.getId(),
                pump.getDiscrepancyEscalationThreshold(), pump.getExpenseApprovalThreshold(),
                pump.getReceiptTolerancePercent(), pump.getDensityTolerance(), pump.getSafeCountTolerance(),
                pump.getSafeCountCutoffTime(), pump.getEarlyStartGraceMinutes(), pump.getRoundingTolerance(),
                pump.getTestVolumeLitres(), pump.getMaxTestLitresPerNozzle(), pump.isBlindCashCount(),
                pump.getShiftDiscrepancyAlertThreshold());

        return toPumpResponse(pump);
    }

    private static BigDecimal validTestLitres(BigDecimal litres, BigDecimal max, String errorCode, String label) {
        if (litres.signum() < 0 || litres.compareTo(max) > 0) {
            throw new BusinessException(errorCode, Map.of("max", max.toPlainString()),
                    label + " must be between 0 and " + max.toPlainString() + " litres.");
        }
        return litres.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal validReceiptTolerance(BigDecimal percent) {
        if (percent.signum() <= 0 || percent.compareTo(MAX_RECEIPT_TOLERANCE_PERCENT) > 0) {
            throw new BusinessException(ErrorCodes.RECEIPT_TOLERANCE_OUT_OF_RANGE, Map.of(),
                    "Receipt tolerance must be more than 0% and at most " + MAX_RECEIPT_TOLERANCE_PERCENT + "%.");
        }
        return percent.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal validDensityTolerance(BigDecimal tolerance) {
        if (tolerance.signum() <= 0 || tolerance.compareTo(MAX_DENSITY_TOLERANCE) > 0) {
            throw new BusinessException(ErrorCodes.DENSITY_TOLERANCE_OUT_OF_RANGE, Map.of(),
                    "Density tolerance must be more than 0 and at most " + MAX_DENSITY_TOLERANCE + " kg/m³.");
        }
        return tolerance.setScale(1, RoundingMode.HALF_UP);
    }

    private static int validEarlyStartGrace(int minutes) {
        if (minutes < 0 || minutes > MAX_EARLY_START_GRACE_MINUTES) {
            throw new BusinessException(ErrorCodes.EARLY_START_GRACE_OUT_OF_RANGE,
                    Map.of("max", MAX_EARLY_START_GRACE_MINUTES),
                    "Early start grace must be between 0 and " + MAX_EARLY_START_GRACE_MINUTES + " minutes.");
        }
        return minutes;
    }

    private static BigDecimal validRoundingTolerance(BigDecimal tolerance) {
        if (tolerance.signum() < 0 || tolerance.compareTo(MAX_ROUNDING_TOLERANCE) > 0) {
            throw new BusinessException(ErrorCodes.ROUNDING_TOLERANCE_OUT_OF_RANGE,
                    Map.of("max", MAX_ROUNDING_TOLERANCE.toPlainString()),
                    "Rounding tolerance must be between ₹0 and ₹" + MAX_ROUNDING_TOLERANCE + ".");
        }
        return tolerance.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal validSafeCountTolerance(BigDecimal tolerance) {
        if (tolerance.signum() < 0 || tolerance.compareTo(MAX_SAFE_COUNT_TOLERANCE) > 0) {
            throw new BusinessException(ErrorCodes.SAFE_COUNT_TOLERANCE_OUT_OF_RANGE,
                    Map.of("max", MAX_SAFE_COUNT_TOLERANCE.toPlainString()),
                    "Safe count tolerance must be between ₹0 and ₹" + MAX_SAFE_COUNT_TOLERANCE + ".");
        }
        return tolerance.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal validShiftDiscrepancyAlertThreshold(BigDecimal threshold) {
        if (threshold.signum() < 0 || threshold.compareTo(MAX_SHIFT_DISCREPANCY_ALERT_THRESHOLD) > 0) {
            throw new BusinessException(ErrorCodes.SHIFT_DISCREPANCY_ALERT_THRESHOLD_OUT_OF_RANGE,
                    Map.of("max", MAX_SHIFT_DISCREPANCY_ALERT_THRESHOLD.toPlainString()),
                    "Shift cash alert amount must be between ₹0 and ₹" + MAX_SHIFT_DISCREPANCY_ALERT_THRESHOLD + ".");
        }
        return threshold.setScale(2, RoundingMode.HALF_UP);
    }

    /** Only a pump that was set up but never used can be deleted; its equipment is removed with it. */
    @Transactional
    public void deletePump(Long pumpId, User currentUser) {
        PumpLocation pump = pumpLocationRepository.findById(pumpId)
                .filter(found -> found.getOwnerId().equals(currentUser.getId()))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.PUMP, "Pump not found"));

        if (shiftRepository.existsByPumpId(pumpId)) {
            throw new BusinessException(ErrorCodes.PUMP_HAS_SHIFTS, Map.of(),
                    "This pump has shifts on record and cannot be deleted.");
        }
        if (userRepository.existsByAssignedPumpIdAndStatus(pumpId, UserStatus.ACTIVE)) {
            throw new BusinessException(ErrorCodes.PUMP_HAS_ACTIVE_STAFF,
                    Map.of(),
                    "This pump still has active staff. Move them to another of your pumps "
                    + "or deactivate them first.");
        }
        if (userRepository.existsByAssignedPumpId(pumpId)) {
            throw new BusinessException(ErrorCodes.PUMP_HAS_DEACTIVATED_STAFF, Map.of(),
                    "This pump still has deactivated staff on record. Move them to another of "
                    + "your pumps from the Staff page first, so their history stays with an owner who can see it.");
        }
        if (creditClientRepository.existsByPumpId(pumpId) || tankerDeliveryRepository.existsByPumpId(pumpId)) {
            throw new BusinessException(ErrorCodes.PUMP_HAS_RECORDED_DATA, Map.of(), HAS_DATA_MESSAGE);
        }

        for (DispensaryUnit du : duRepository.findByPumpIdOrderByDuNumberAsc(pumpId)) {
            nozzleRepository.deleteAll(nozzleRepository.findByDuIdOrderByNozzleNumberAsc(du.getId()));
            duRepository.delete(du);
        }
        tankRepository.deleteAll(tankRepository.findByPumpId(pumpId));
        pumpLocationRepository.delete(pump);
        try {
            pumpLocationRepository.flush();
        } catch (DataIntegrityViolationException e) {
            log.warn("Pump {} delete refused by remaining references: {}", pumpId, e.getMostSpecificCause().getMessage());
            throw new BusinessException(ErrorCodes.PUMP_HAS_RECORDED_DATA, Map.of(), HAS_DATA_MESSAGE);
        }
        log.info("Pump deleted: pump={}, owner={}", pumpId, currentUser.getId());
    }

    private PumpResponse toPumpResponse(PumpLocation pump) {
        List<DUResponse> activeDUs = dispensaryUnitService.getActiveDUs(pump.getId());

        return PumpResponse.builder()
                .id(pump.getId())
                .name(pump.getName())
                .address(pump.getAddress())
                .maxDuCount(pump.getMaxDuCount())
                .ownerId(pump.getOwnerId())
                .createdAt(pump.getCreatedAt())
                .discrepancyEscalationThreshold(pump.getDiscrepancyEscalationThreshold())
                .expenseApprovalThreshold(pump.getExpenseApprovalThreshold())
                .gstin(pump.getGstin())
                .legalName(pump.getLegalName())
                .stateName(pump.getStateName())
                .invoicePrefix(pump.getInvoicePrefix())
                .receiptTolerancePercent(pump.getReceiptTolerancePercent())
                .densityTolerance(pump.getDensityTolerance())
                .safeCountTolerance(pump.getSafeCountTolerance())
                .safeCountCutoffTime(pump.getSafeCountCutoffTime())
                .demo(pump.isDemo())
                .earlyStartGraceMinutes(pump.getEarlyStartGraceMinutes())
                .testVolumeLitres(pump.getTestVolumeLitres())
                .maxTestLitresPerNozzle(pump.getMaxTestLitresPerNozzle())
                .roundingTolerance(pump.getRoundingTolerance())
                .shiftDiscrepancyAlertThreshold(pump.getShiftDiscrepancyAlertThreshold())
                .blindCashCount(pump.isBlindCashCount())
                .dus(activeDUs)
                .build();
    }
}
