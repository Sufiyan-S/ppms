package com.ppms.shift;

import com.ppms.fleet.PendingVehicleUsage;
import com.ppms.fleet.VehicleCreditCheck;
import com.ppms.fleet.VehicleCreditDecision;
import com.ppms.fleet.VehicleCreditInput;
import com.ppms.cash.CashEvent;
import com.ppms.cash.CashEventRepository;
import com.ppms.cash.CashEventType;
import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.common.time.BusinessClock;
import com.ppms.credit.CloseCreditOverride;
import com.ppms.credit.CreditAccountPolicyService;
import com.ppms.credit.CreditClient;
import com.ppms.credit.CreditInterestService;
import com.ppms.dayclose.ClosedDayGuard;
import com.ppms.fuel.FuelType;
import com.ppms.fuel.GlobalFuelPriceRepository;
import com.ppms.invoice.InvoicedSaleGuard;
import com.ppms.pump.CurrentShiftWindow;
import com.ppms.pump.DispensaryUnit;
import com.ppms.pump.Nozzle;
import com.ppms.pump.NozzleStatus;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.pump.PumpShiftDefinitionService;
import com.ppms.pump.TankStatus;
import com.ppms.pump.UndergroundTank;
import com.ppms.pump.UndergroundTankRepository;
import com.ppms.user.User;
import com.ppms.user.UserGender;
import com.ppms.user.UserRepository;
import com.ppms.user.UserRole;
import com.ppms.user.UserStatus;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShiftLifecycleSupportService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final ShiftRepository shiftRepository;
    private final ShiftFuelReadingRepository fuelReadingRepository;
    private final GlobalFuelPriceRepository fuelPriceRepository;
    private final UndergroundTankRepository tankRepository;
    private final ShiftCreditEntryRepository creditEntryRepository;
    private final CreditAccountPolicyService creditAccountPolicyService;
    private final PumpShiftDefinitionService shiftDefinitionService;
    private final com.ppms.pump.PumpClosureRepository pumpClosureRepository;
    private final com.ppms.pump.NozzleCalibrationLogRepository calibrationLogRepository;
    private final CashEventRepository cashEventRepository;
    private final UserRepository userRepository;
    private final BusinessClock businessClock;
    private final InvoicedSaleGuard invoicedSaleGuard;
    private final VehicleCreditCheck vehicleCreditCheck;
    private final ClosedDayGuard closedDayGuard;
    private final PumpLocationRepository pumpLocationRepository;
    private final ShiftPriceSegmentService priceSegmentService;
    private final CreditInterestService creditInterestService;
    private final ShiftOperatorRepository shiftOperatorRepository;

    /**
     * The pump's active operator, with their user row locked until the transaction ends, so two requests cannot both
     * see them free and put them on two shifts at once.
     */
    public User findOperatorForPump(Long operatorId, Long pumpId) {
        User operator = userRepository.findByIdForUpdate(operatorId)
                .filter(user -> isOperatorOfPump(user, pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.OPERATOR, "Operator not found"));
        if (operator.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCodes.OPERATOR_INACTIVE, Map.of("operatorName", operator.getFullName()),
                    operator.getFullName() + " is inactive and cannot be assigned a shift.");
        }
        return operator;
    }

    /** An operator of the pump, active or not: a historical shift may name someone who has since left. */
    public User findOperatorOfPumpIncludingInactive(Long operatorId, Long pumpId) {
        return userRepository.findById(operatorId)
                .filter(user -> isOperatorOfPump(user, pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.OPERATOR, "Operator not found"));
    }

    private static boolean isOperatorOfPump(User user, Long pumpId) {
        return user.getRole() == UserRole.OPERATOR && pumpId.equals(user.getAssignedPumpId());
    }

    /**
     * Validates that a shift can be opened for the given nozzles on the given DU.
     *
     * Checks (in order):
     * 1. All nozzles belong to the specified DU
     * 2. Per nozzle: calibration not overdue, status ACTIVE, not already on an open shift
     * 3. Per nozzle: fuel price set, tank mapped and active
     * 4. Operator does not already have an open shift, nor works another operator's shift
     * 5. Pump is not closed on the shift's business date
     * 6. Night-shift consent for female operators
     *
     * Returns the chosen or suggested shift window and the business date of the shift.
     */
    public CurrentShiftWindow validateShiftCanOpen(DispensaryUnit du, List<Nozzle> nozzles, User operator,
                                                   OpenShiftRequest request) {
        requireNozzlesCanStart(du, nozzles);

        shiftRepository.findOpenShiftByOperator(operator.getId()).map(Shift::getId)
                .or(() -> shiftOperatorRepository.findByOperatorIdAndLeftAtIsNull(operator.getId()).map(ShiftOperator::getShiftId))
                .ifPresent(existingShiftId -> {
                    throw new BusinessException(ErrorCodes.OPERATOR_SHIFT_ALREADY_OPEN,
                            Map.of("operatorName", operator.getFullName(), "shiftId", existingShiftId),
                            operator.getFullName() + " already has an open shift (ID " + existingShiftId + ").");
                });

        CurrentShiftWindow window = shiftDefinitionService.windowForOpening(du.getPumpId(), request.getShiftDefinitionId(),
                request.getShiftDate());
        rejectClosedPump(du.getPumpId(), window.shiftDate());
        rejectNightShiftWithoutConsent(window.definition().isNightShift(), operator);
        return window;
    }

    /**
     * The checks a shift on these nozzles needs however it starts, opened or taken over: the pump is not closed and
     * its day not closed on the shift's date, and every nozzle can sell.
     */
    public void requireShiftCanStart(DispensaryUnit du, List<Nozzle> nozzles, LocalDate shiftDate) {
        rejectClosedPump(du.getPumpId(), shiftDate);
        closedDayGuard.requireOpen(du.getPumpId(), shiftDate);
        requireNozzlesCanStart(du, nozzles);
    }

    private void rejectClosedPump(Long pumpId, LocalDate shiftDate) {
        pumpClosureRepository.findByPumpIdAndClosureDate(pumpId, shiftDate)
                .ifPresent(closure -> {
                    throw new BusinessException(ErrorCodes.PUMP_CLOSED_TODAY,
                            Map.of("closureDate", closure.getClosureDate().toString(),
                                   "reason", String.valueOf(closure.getReason())),
                            "This pump is closed on " + closure.getClosureDate() + ": " + closure.getReason() +
                            ". Remove the closure record in Setup → Closures if operations have resumed.");
                });
    }

    /** Per nozzle: on the DU, calibrated, active, on no open shift, priced, and mapped to an active tank. */
    private void requireNozzlesCanStart(DispensaryUnit du, List<Nozzle> nozzles) {
        Long pumpId = du.getPumpId();
        for (Nozzle nozzle : nozzles) {
            if (!nozzle.getDuId().equals(du.getId())) {
                throw new BusinessException(ErrorCodes.NOZZLE_NOT_IN_DU,
                        Map.of("nozzleNumber", nozzle.getNozzleNumber(), "duName", du.getName()),
                        "Nozzle #" + nozzle.getNozzleNumber() + " does not belong to DU '" + du.getName() + "'.");
            }

            rejectExpiredCalibration(nozzle);

            if (nozzle.getStatus() != NozzleStatus.ACTIVE) {
                throw new BusinessException(ErrorCodes.NOZZLE_INACTIVE,
                        Map.of("nozzleNumber", nozzle.getNozzleNumber()),
                        "Nozzle #" + nozzle.getNozzleNumber() + " is inactive and cannot accept shifts.");
            }

            shiftRepository.findOpenShiftByNozzle(nozzle.getId()).ifPresent(existing -> {
                throw new BusinessException(ErrorCodes.NOZZLE_SHIFT_ALREADY_OPEN,
                        Map.of("nozzleNumber", nozzle.getNozzleNumber(), "shiftId", existing.getId()),
                        "Nozzle #" + nozzle.getNozzleNumber() + " already has an open shift (ID " + existing.getId() + ").");
            });

            BigDecimal price = getLatestPrice(pumpId, nozzle.getFuelType());
            if (price == null) {
                throw new BusinessException(ErrorCodes.FUEL_PRICE_NOT_SET,
                        Map.of("fuelTypeCode", nozzle.getFuelType().name()),
                        "No price is set for " + nozzle.getFuelType() +
                        " on this pump. Please set a price before opening a shift.");
            }

            if (nozzle.getTankId() == null) {
                throw new BusinessException(ErrorCodes.NOZZLE_HAS_NO_TANK,
                        Map.of("fuelTypeCode", nozzle.getFuelType().name(), "nozzleNumber", nozzle.getNozzleNumber()),
                        nozzle.getFuelType() + " nozzle #" + nozzle.getNozzleNumber() +
                        " has no tank mapped. Please assign a tank in Setup before opening a shift.");
            }

            tankRepository.findById(nozzle.getTankId()).ifPresent(tank -> {
                if (tank.getStatus() == TankStatus.INACTIVE) {
                    throw new BusinessException(ErrorCodes.NOZZLE_TANK_INACTIVE,
                            Map.of("tankName", tank.getTankIdentifier(), "fuelTypeCode", nozzle.getFuelType().name(),
                                    "nozzleNumber", nozzle.getNozzleNumber()),
                            "Tank '" + tank.getTankIdentifier() + "' mapped to " + nozzle.getFuelType() +
                            " nozzle #" + nozzle.getNozzleNumber() +
                            " is currently inactive. Re-enable the tank or remap the nozzle before opening a shift.");
                }
            });
        }
    }

    public void rejectExpiredCalibration(Nozzle nozzle) {
        calibrationLogRepository.findLatestByNozzleId(nozzle.getId()).ifPresent(latest -> {
            if (latest.getNextCalibrationDue() != null
                    && businessClock.today().isAfter(latest.getNextCalibrationDue())) {
                throw new BusinessException(ErrorCodes.NOZZLE_CALIBRATION_EXPIRED,
                        Map.of("nozzleNumber", nozzle.getNozzleNumber(),
                               "dueDate", latest.getNextCalibrationDue().toString()),
                        "Nozzle #" + nozzle.getNozzleNumber() + " calibration was due on " +
                        latest.getNextCalibrationDue() + " and has expired. " +
                        "Log a new calibration record (Setup → Calibration) before opening a shift.");
            }
        });
    }

    public void rejectNightShiftWithoutConsent(boolean isNightShift, User operator) {
        if (isNightShift
                && operator.getGender() == UserGender.FEMALE
                && !operator.isNightShiftConsent()) {
            throw new BusinessException(ErrorCodes.OPERATOR_NO_NIGHT_SHIFT_CONSENT,
                    Map.of("operatorName", operator.getFullName()),
                    operator.getFullName() + " has not given consent to work night shifts and cannot be assigned to this shift.");
        }
    }

    /**
     * Creates one ShiftFuelReading per nozzle using each nozzle's stored lastReading as the start reading. The pump row
     * is locked before the prices are read, so a concurrent price change either splits this shift or comes after it.
     */
    public void createOpeningReadings(Long shiftId, Long pumpId, List<Nozzle> nozzles) {
        pumpLocationRepository.findByIdForUpdate(pumpId);
        List<ShiftFuelReading> readings = nozzles.stream()
                .map(nozzle -> ShiftFuelReading.builder()
                        .shiftId(shiftId)
                        .nozzleId(nozzle.getId())
                        .fuelType(nozzle.getFuelType())
                        .tankId(nozzle.getTankId())
                        .startReading(nozzle.getLastReading())
                        .priceSnapshot(getLatestPrice(pumpId, nozzle.getFuelType()))
                        .build())
                .toList();
        fuelReadingRepository.saveAll(readings);
    }

    /**
     * Processes end readings for all nozzles in the shift. Litres are priced per price segment when the price changed
     * while the shift was open. A difference between collected and due within the pump's rounding tolerance closes
     * the shift balanced and is kept as a rounding adjustment instead of a discrepancy.
     *
     * @param maxMeterByNozzleId maps nozzleId → its maxMeterValue for rollover detection
     * @param cashDropped        confirmed drops already in the safe, collected on top of the cash in the bag
     */
    public ClosingSummary processClosingReadings(Long pumpId, Map<Long, BigDecimal> maxMeterByNozzleId,
                                                  CloseShiftRequest request, BigDecimal cashDropped,
                                                  List<ShiftFuelReading> readings) {
        rejectDuplicateNozzles(request.getFuelReadings().stream()
                .map(CloseShiftRequest.OutletEndReadingRequest::nozzleId)
                .toList());
        Map<Long, BigDecimal> endReadingByNozzleId = request.getFuelReadings().stream()
                .collect(Collectors.toMap(
                        CloseShiftRequest.OutletEndReadingRequest::nozzleId,
                        CloseShiftRequest.OutletEndReadingRequest::endReading));
        Map<Long, BigDecimal> testLitresByNozzleId = new HashMap<>();
        request.getFuelReadings().stream()
                .filter(reading -> reading.testLitres() != null)
                .forEach(reading -> testLitresByNozzleId.put(reading.nozzleId(), reading.testLitres()));

        Map<Long, List<ShiftReadingPriceSegment>> segmentsByReading = priceSegmentService.segmentsByReading(readings);
        BigDecimal totalDue = ZERO;
        for (ShiftFuelReading reading : readings) {
            if (!endReadingByNozzleId.containsKey(reading.getNozzleId())) {
                throw new BusinessException(ErrorCodes.END_READING_MISSING,
                        Map.of("fuelTypeCode", reading.getFuelType().name()),
                        "End reading missing for " + reading.getFuelType() + " nozzle");
            }
            BigDecimal endReading = endReadingByNozzleId.get(reading.getNozzleId());
            BigDecimal maxMeter = maxMeterByNozzleId.getOrDefault(reading.getNozzleId(), new BigDecimal("99999999.999"));

            if (endReading.compareTo(ZERO) < 0) {
                throw new BusinessException(ErrorCodes.END_READING_NEGATIVE,
                        Map.of("fuelTypeCode", reading.getFuelType().name()),
                        "End reading for " + reading.getFuelType() + " nozzle cannot be negative. " +
                        "Please verify the meter reading.");
            }
            if (endReading.compareTo(maxMeter) > 0) {
                throw new BusinessException(ErrorCodes.END_READING_ABOVE_METER_MAX, Map.of("endReading", endReading.toPlainString(),
                                "maxMeter", maxMeter.toPlainString(), "fuelTypeCode", reading.getFuelType().name()),
                        "End reading " + endReading.toPlainString() + " exceeds the maximum meter value of " +
                        maxMeter.toPlainString() + " for the " + reading.getFuelType() + " nozzle. " +
                        "Please verify the meter reading.");
            }

            if (endReading.compareTo(reading.getStartReading()) < 0
                    && !MeterRollover.canRollOver(reading.getStartReading(), endReading, maxMeter)) {
                throw new BusinessException(ErrorCodes.CLOSING_READING_BELOW_OPENING,
                        Map.of("closingReading", endReading.toPlainString(),
                                "openingReading", reading.getStartReading().toPlainString(),
                                "fuelTypeCode", reading.getFuelType().name()),
                        "Closing reading " + endReading.toPlainString() + " is below the opening reading " +
                        reading.getStartReading().toPlainString() + " for the " + reading.getFuelType() +
                        " nozzle. Please verify the meter reading.");
            }

            BigDecimal meterLitres = MeterRollover.unitsBetween(reading.getStartReading(), endReading, maxMeter);
            BigDecimal testLitres = ShiftTestLitresService.validTestLitres(reading,
                    testLitresByNozzleId.getOrDefault(reading.getNozzleId(), reading.getTestLitres()), meterLitres);
            BigDecimal unitsSold = meterLitres.subtract(testLitres);
            List<ShiftReadingPriceSegment> segments = segmentsByReading.get(reading.getId());
            BigDecimal salesAmount = segments == null
                    ? unitsSold.multiply(reading.getPriceSnapshot())
                    : priceSegmentService.priceBySegments(reading, segments, endReading, maxMeter, testLitres);
            reading.setEndReading(endReading);
            reading.setTestLitres(testLitres);
            reading.setUnitsSold(unitsSold);
            reading.setSalesAmount(salesAmount);
            totalDue = totalDue.add(salesAmount);
        }
        fuelReadingRepository.saveAll(readings);

        BigDecimal totalCollected = request.getCashCollected()
                .add(cashDropped)
                .add(request.getUpiCollected())
                .add(request.getCardCollected())
                .add(request.getFleetCardCollected())
                .add(request.getCreditTotal());
        return summariseCollections(pumpId, totalDue, totalCollected);
    }

    /**
     * Compares what was collected with what was due. A difference within the pump's rounding tolerance closes the
     * shift balanced and is kept as a rounding adjustment instead of a discrepancy.
     */
    public ClosingSummary summariseCollections(Long pumpId, BigDecimal totalDue, BigDecimal collected) {
        BigDecimal roundedTotalDue = totalDue.setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalCollected = collected.setScale(2, RoundingMode.HALF_UP);
        BigDecimal difference = totalCollected.subtract(roundedTotalDue).setScale(2, RoundingMode.HALF_UP);
        ClosingSummary.ClosingSummaryBuilder summary = ClosingSummary.builder()
                .totalDue(roundedTotalDue)
                .totalCollected(totalCollected);
        if (difference.signum() == 0 || difference.abs().compareTo(roundingToleranceOf(pumpId)) <= 0) {
            return summary
                    .discrepancyAmount(ZERO.setScale(2))
                    .roundingAdjustment(difference.signum() == 0 ? null : difference)
                    .status(ShiftStatus.CLOSED_BALANCED)
                    .build();
        }
        return summary
                .discrepancyAmount(difference.abs())
                .discrepancyType(difference.signum() < 0 ? DiscrepancyType.SHORT : DiscrepancyType.OVER)
                .status(ShiftStatus.CLOSED_DISCREPANCY_PENDING)
                .build();
    }

    /**
     * One nozzle dispensing more than its whole tank holds in a single shift is almost always a mistyped reading or a
     * false rollover, so such litres are saved only once the user confirms them.
     */
    public void requireConfirmationForLitresAboveTankCapacity(List<ShiftFuelReading> readings, boolean confirmed) {
        if (confirmed) {
            return;
        }
        Map<Long, UndergroundTank> tankById = tankRepository.findAllById(readings.stream()
                        .map(ShiftFuelReading::getTankId).filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(UndergroundTank::getId, tank -> tank));
        for (ShiftFuelReading reading : readings) {
            UndergroundTank tank = reading.getTankId() != null ? tankById.get(reading.getTankId()) : null;
            BigDecimal meterLitres = reading.meterLitres();
            if (tank == null || tank.getCapacity() == null || meterLitres == null
                    || meterLitres.compareTo(tank.getCapacity()) <= 0) {
                continue;
            }
            throw new BusinessException(ErrorCodes.SHIFT_LITRES_ABOVE_TANK_CAPACITY,
                    Map.of("fuelTypeCode", reading.getFuelType().name(),
                            "meterLitres", meterLitres.setScale(3, RoundingMode.HALF_UP).toPlainString(),
                            "tankName", tank.getTankIdentifier(),
                            "capacity", tank.getCapacity().setScale(0, RoundingMode.HALF_UP).toPlainString()),
                    "The " + reading.getFuelType() + " nozzle shows " + meterLitres.setScale(3, RoundingMode.HALF_UP)
                            + " L dispensed in one shift, more than tank '" + tank.getTankIdentifier() + "' holds ("
                            + tank.getCapacity().setScale(0, RoundingMode.HALF_UP) + " L). Check the readings; if they are"
                            + " right, confirm to save them.");
        }
    }

    public List<CloseShiftRequest.CreditEntryRequest> validateCloseCreditEntries(Long shiftId, BigDecimal creditTotal,
                                                                                  List<CloseShiftRequest.CreditEntryRequest> creditEntries,
                                                                                  Collection<Long> replacedEntryIds) {
        List<CloseShiftRequest.CreditEntryRequest> safeEntries = creditEntries == null ? Collections.emptyList() : creditEntries;
        Set<Long> replacedIds = replacedEntryIds == null ? Set.of() : new HashSet<>(replacedEntryIds);
        List<ShiftCreditEntry> shiftEntries = creditEntryRepository.findByShiftId(shiftId);
        Set<Long> activeEntryIds = shiftEntries.stream()
                .filter(e -> !"VOIDED".equals(e.getVoidStatus()))
                .map(ShiftCreditEntry::getId)
                .collect(Collectors.toSet());
        if (!activeEntryIds.containsAll(replacedIds)) {
            throw new BusinessException(ErrorCodes.CREDIT_ENTRY_NOT_REPLACEABLE,
                    Map.of(),
                    "Only active credit entries of this shift can be replaced at close.");
        }

        BigDecimal preExistingCreditSum = shiftEntries.stream()
                .filter(e -> activeEntryIds.contains(e.getId()) && !replacedIds.contains(e.getId()))
                .map(ShiftCreditEntry::getAmount)
                .reduce(ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        BigDecimal newEntriesSum = safeEntries.stream()
                .map(CloseShiftRequest.CreditEntryRequest::amount)
                .reduce(ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal allCreditSum = preExistingCreditSum.add(newEntriesSum).setScale(2, RoundingMode.HALF_UP);
        BigDecimal expectedCreditTotal = creditTotal.setScale(2, RoundingMode.HALF_UP);

        if (expectedCreditTotal.compareTo(ZERO) > 0 && safeEntries.isEmpty() && preExistingCreditSum.compareTo(ZERO) == 0) {
            throw new BusinessException(ErrorCodes.CREDIT_ENTRIES_REQUIRED, Map.of(),
                    "Credit entries are required when credit total is greater than zero. " +
                    "Please add each client's name and amount.");
        }
        if (allCreditSum.compareTo(expectedCreditTotal) != 0) {
            throw new BusinessException(ErrorCodes.CREDIT_ENTRIES_TOTAL_MISMATCH,
                    Map.of("entriesTotal", allCreditSum.toPlainString(),
                            "alreadyRecorded", preExistingCreditSum.toPlainString(),
                            "creditTotal", expectedCreditTotal.toPlainString()),
                    "Sum of all credit entries (₹" + allCreditSum + ", of which ₹" + preExistingCreditSum +
                    " was already recorded during the shift) does not match the credit total (₹" + expectedCreditTotal +
                    "). A credit entry may have been added while you were closing — reload the shift and check the entries.");
        }
        return safeEntries;
    }

    public void voidReplacedCreditEntries(Long pumpId, Collection<Long> replacedEntryIds, User currentUser) {
        if (replacedEntryIds == null || replacedEntryIds.isEmpty()) {
            return;
        }
        List<ShiftCreditEntry> replaced = creditEntryRepository.findAllByIdForUpdate(replacedEntryIds);
        closedDayGuard.requireOpen(pumpId, replaced.stream().map(ShiftCreditEntry::getSaleDate).toList());
        invoicedSaleGuard.requireFuelEntriesNotInvoiced(replaced.stream().map(ShiftCreditEntry::getId).toList());
        creditAccountPolicyService.lockLimitHoldersOfClients(replaced.stream()
                .map(ShiftCreditEntry::getClientId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        for (ShiftCreditEntry entry : replaced) {
            entry.setVoidStatus("VOIDED");
            entry.setVoidReason("Replaced by a corrected entry at shift close");
            entry.setVoidedByUserId(currentUser.getId());
            entry.setVoidedAt(businessClock.now());
        }
        creditEntryRepository.saveAll(replaced);
    }

    /**
     * Saves the credit entries captured at close after checking each client's limit, hold and billing cycle. With an
     * override, blocked clients are let through; the credit policy accepts it only from an Owner/Admin with a reason
     * and records each one.
     */
    public void persistCloseCreditEntries(Long shiftId, Long pumpId, LocalDate saleDate,
                                          List<CloseShiftRequest.CreditEntryRequest> creditEntries,
                                          CloseCreditOverride override, User currentUser) {
        List<CreditClient> clients = matchClients(pumpId, creditEntries);
        Map<CreditClient, BigDecimal> amountByClient = amountByClient(creditEntries, clients);
        if (override != null) {
            creditAccountPolicyService.validateCreditLimits(amountByClient, override);
        } else {
            creditAccountPolicyService.validateCreditLimits(amountByClient);
        }
        saveCreditEntries(shiftId, saleDate, creditEntries, clients, currentUser);
    }

    /**
     * Saves a backfilled shift's credit sales. They already happened, so today's limit, hold and billing cycle do not
     * apply to them; the clients' limit holders are still locked while the entries are written.
     */
    public void persistHistoricalCreditEntries(Long shiftId, Long pumpId, LocalDate saleDate,
                                               List<CloseShiftRequest.CreditEntryRequest> creditEntries, User currentUser) {
        List<CreditClient> clients = matchClients(pumpId, creditEntries);
        creditAccountPolicyService.lockLimitHoldersOfClients(clients.stream().map(CreditClient::getId)
                .collect(Collectors.toSet()));
        saveCreditEntries(shiftId, saleDate, creditEntries, clients, currentUser);
    }

    private List<CreditClient> matchClients(Long pumpId, List<CloseShiftRequest.CreditEntryRequest> creditEntries) {
        return creditEntries.stream()
                .map(entry -> creditAccountPolicyService.requireClientForCreditEntry(pumpId, entry.clientId(), entry.clientName()))
                .toList();
    }

    private static Map<CreditClient, BigDecimal> amountByClient(List<CloseShiftRequest.CreditEntryRequest> creditEntries,
                                                                List<CreditClient> clients) {
        Map<CreditClient, BigDecimal> amountByClient = new LinkedHashMap<>();
        for (int i = 0; i < creditEntries.size(); i++) {
            amountByClient.merge(clients.get(i), creditEntries.get(i).amount().setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        }
        return amountByClient;
    }

    private void saveCreditEntries(Long shiftId, LocalDate saleDate, List<CloseShiftRequest.CreditEntryRequest> creditEntries,
                                   List<CreditClient> clients, User currentUser) {
        Map<String, BigDecimal> priceByFuelType = creditPricesOf(shiftId);
        PendingVehicleUsage pendingUsage = new PendingVehicleUsage();
        List<ShiftCreditEntry> toSave = new ArrayList<>();
        for (int i = 0; i < creditEntries.size(); i++) {
            CloseShiftRequest.CreditEntryRequest entry = creditEntries.get(i);
            toSave.add(buildCreditEntry(shiftId, clients.get(i), entry.clientName(), entry.billNo(),
                    entry.amount().setScale(2, RoundingMode.HALF_UP), saleDate, entry.fuelType(), entry.description(), entry.vehicleInput(), priceByFuelType, pendingUsage));
        }
        creditEntryRepository.saveAll(toSave);
        creditInterestService.recalculateChargedInterestForSales(
                clients.stream().map(CreditClient::getId).toList(), saleDate,
                "Recalculated after credit sales dated " + saleDate, currentUser);
    }

    /**
     * A credit entry with its vehicle checked and its litres worked out at the shift's price. The caller holds the
     * client group's limit-holder lock.
     */
    public ShiftCreditEntry buildCreditEntry(Long shiftId, CreditClient client, String clientName, String billNo,
                                             BigDecimal amount, LocalDate saleDate, String fuelType, String description,
                                             VehicleCreditInput vehicleInput, Map<String, BigDecimal> priceByFuelType,
                                             PendingVehicleUsage pendingUsage) {
        BigDecimal price = fuelType != null ? priceByFuelType.get(fuelType) : null;
        BigDecimal litres = price != null && price.signum() > 0
                ? amount.divide(price, 2, RoundingMode.HALF_UP)
                : null;
        VehicleCreditDecision vehicle = vehicleCreditCheck.check(client, vehicleInput, fuelType, amount, litres,
                saleDate, pendingUsage);
        return ShiftCreditEntry.builder()
                .shiftId(shiftId)
                .clientId(client.getId())
                .clientName(clientName)
                .billNo(billNo)
                .amount(amount)
                .saleDate(saleDate)
                .fuelType(fuelType)
                .description(description)
                .litres(litres)
                .vehicleId(vehicle.vehicleId())
                .vehicleRegistration(vehicle.registration())
                .driverName(vehicle.driverName())
                .driverPhone(vehicle.driverPhone())
                .vehicleFlag(vehicle.flag())
                .build();
    }

    /** The Owner/Admin override asked for with the close, or null when credit for blocked clients is not allowed. */
    public static CloseCreditOverride closeCreditOverrideOf(CloseShiftRequest request, Long shiftId, User currentUser) {
        return Boolean.TRUE.equals(request.getAllowBlockedCredit())
                ? new CloseCreditOverride(shiftId, request.getBlockedCreditReason(), currentUser)
                : null;
    }

    /** The price each fuel of the shift sells at now, by fuel type name. */
    public Map<String, BigDecimal> creditPricesOf(Long shiftId) {
        return priceSegmentService.currentPricesOf(fuelReadingRepository.findByShiftId(shiftId));
    }

    /**
     * Only the bag cash enters the safe here: confirmed drops already did when they were confirmed. It is dated on the
     * shift's business day, so a night shift closed after midnight lands on the day its DAY sheet counts it.
     */
    public void createCashCollectionEvent(Shift shift, User currentUser, List<Nozzle> nozzles) {
        BigDecimal bagCash = shift.getCashCollected() == null ? ZERO
                : shift.getCashCollected().subtract(shift.getCashDropped() == null ? ZERO : shift.getCashDropped());
        if (bagCash.compareTo(ZERO) <= 0) {
            return;
        }
        String nozzleLabel = nozzles != null && !nozzles.isEmpty()
                ? "Nozzles " + nozzles.stream().map(n -> "#" + n.getNozzleNumber()).collect(Collectors.joining(", "))
                : "Shift #" + shift.getId();
        cashEventRepository.save(CashEvent.builder()
                .pumpId(shift.getPumpId())
                .eventType(CashEventType.CASH_IN)
                .amount(bagCash.setScale(2, RoundingMode.HALF_UP))
                .description("Cash collection from " + nozzleLabel + " shift close (Shift #" + shift.getId() + ")")
                .eventDate(shift.getShiftDate())
                .shiftId(shift.getId())
                .recordedByUserId(currentUser.getId())
                .build());
        log.info("Auto-created CASH_IN event for shift {}: amount={}", shift.getId(), bagCash);
    }

    public void createCashRecoveryEvent(Shift shift, User currentUser) {
        cashEventRepository.save(CashEvent.builder()
                .pumpId(shift.getPumpId())
                .eventType(CashEventType.CASH_IN)
                .amount(shift.getCashRecoveryAmount().setScale(2, RoundingMode.HALF_UP))
                .description("Cash recovered from operator for the shortage on Shift #" + shift.getId())
                .eventDate(businessClock.today())
                .recordedByUserId(currentUser.getId())
                .build());
        log.info("Auto-created CASH_IN event for cash recovery on shift {}: amount={}",
                shift.getId(), shift.getCashRecoveryAmount());
    }

    /**
     * A pending discrepancy above the pump's escalation threshold becomes CLOSED_DISCREPANCY_PENDING_APPROVAL,
     * so only OWNER/ADMIN can resolve it.
     */
    public ShiftStatus escalateStatusIfNeeded(ShiftStatus base, BigDecimal discrepancyAmount, Long pumpId) {
        if (base != ShiftStatus.CLOSED_DISCREPANCY_PENDING) return base;
        if (discrepancyAmount == null || discrepancyAmount.compareTo(ZERO) <= 0) return base;
        return pumpLocationRepository.findById(pumpId)
                .map(pump -> discrepancyAmount.compareTo(pump.getDiscrepancyEscalationThreshold()) > 0
                        ? ShiftStatus.CLOSED_DISCREPANCY_PENDING_APPROVAL
                        : base)
                .orElse(base);
    }

    /** Request ids must be unique; a repeated nozzle would otherwise fail deep inside a map collector. */
    public void rejectDuplicateNozzles(List<Long> nozzleIds) {
        if (nozzleIds.size() != new HashSet<>(nozzleIds).size()) {
            throw new BusinessException(ErrorCodes.NOZZLE_REPEATED_IN_REQUEST,
                    Map.of(),
                    "Each nozzle can only appear once in the request.");
        }
    }

    private BigDecimal getLatestPrice(Long pumpId, FuelType fuelType) {
        return fuelPriceRepository.findFirstByPumpIdAndFuelTypeOrderByEffectiveFromDesc(pumpId, fuelType)
                .map(price -> price.getPricePerUnit())
                .orElse(null);
    }

    private BigDecimal roundingToleranceOf(Long pumpId) {
        return pumpLocationRepository.findById(pumpId)
                .map(PumpLocation::getRoundingTolerance)
                .orElse(PumpLocation.DEFAULT_ROUNDING_TOLERANCE);
    }

    @Getter
    @Builder
    public static class ClosingSummary {
        private BigDecimal totalDue;
        private BigDecimal totalCollected;
        private BigDecimal discrepancyAmount;
        private DiscrepancyType discrepancyType;
        private ShiftStatus status;
        /** Collected minus due when that difference was absorbed as rounding; null otherwise. */
        private BigDecimal roundingAdjustment;
    }
}
