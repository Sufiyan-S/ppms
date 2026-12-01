package com.ppms.shift;

import com.ppms.cash.CashEvent;
import com.ppms.cash.CashEventRepository;
import com.ppms.cash.CashEventType;
import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.common.time.BusinessClock;
import com.ppms.dayclose.ClosedDayGuard;
import com.ppms.fuel.FuelType;
import com.ppms.fuel.GlobalFuelPrice;
import com.ppms.fuel.GlobalFuelPriceRepository;
import com.ppms.inventory.DipCheckRepository;
import com.ppms.pump.DispensaryUnit;
import com.ppms.pump.DispensaryUnitRepository;
import com.ppms.pump.Nozzle;
import com.ppms.pump.NozzleRepository;
import com.ppms.pump.PumpShiftDefinition;
import com.ppms.pump.PumpShiftDefinitionRepository;
import com.ppms.pump.UndergroundTankRepository;
import com.ppms.report.BalanceSheetStalenessService;
import com.ppms.report.StaleReasons;
import com.ppms.settlement.PaymentSettlement;
import com.ppms.settlement.PaymentSettlementRepository;
import com.ppms.settlement.SettlementPaymentType;
import com.ppms.user.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShiftBackfillService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final ShiftRepository shiftRepository;
    private final ShiftNozzleRepository shiftNozzleRepository;
    private final ShiftFuelReadingRepository fuelReadingRepository;
    private final ShiftCreditEntryRepository creditEntryRepository;
    private final NozzleRepository nozzleRepository;
    private final DispensaryUnitRepository duRepository;
    private final GlobalFuelPriceRepository fuelPriceRepository;
    private final PumpShiftDefinitionRepository shiftDefinitionRepository;
    private final PaymentSettlementRepository settlementRepository;
    private final ShiftLifecycleSupportService lifecycleSupportService;
    private final ShiftReadModelService shiftReadModelService;
    private final ShiftFuelDeductionService fuelDeductionService;
    private final ShiftTestLitresService testLitresService;
    private final BusinessClock businessClock;
    private final BalanceSheetStalenessService balanceSheetStalenessService;
    private final ClosedDayGuard closedDayGuard;
    private final DipCheckRepository dipCheckRepository;
    private final UndergroundTankRepository tankRepository;
    private final CashEventRepository cashEventRepository;
    private final ShiftDiscrepancyAlert shiftDiscrepancyAlert;

    private record StockScope(Long tankId, FuelType fuelType) {}

    /** Litres a backfilled shift draws from a tank, or from the fuel type when the nozzle had no tank. */
    private record StockNeed(Long tankId, FuelType fuelType, BigDecimal litres) {}

    /**
     * Backfills a historical closed shift for a pump.
     *
     * Intended for Admin/Owner use when a pump is onboarded and the owner wants to
     * enter past shift data. The resulting shift is stored with status
     * CLOSED_BALANCED or CLOSED_DISCREPANCY_PENDING and isBackfilled=true.
     *
     * Rules enforced:
     * - shiftDate must be within the last 365 days and not today or future
     * - shiftDefinitionId must belong to this pump
     * - closingReading >= openingReading for every nozzle (rollover not supported for backfill), both within the meter
     * - No existing shift for the same nozzle + shiftDate + shiftDefinitionId (duplicate guard), and no shift on the
     *   nozzle whose meter range overlaps this one
     * - No dip check on the tank after the shift started: the dip already set the tank to what was really in it
     * - A historical fuel price must exist for each fuel type at the shift start
     * - Inventory lots must exist and have sufficient stock (user must record deliveries first)
     * - creditTotal equals the credit entries; collections are compared with the due amount as at a live close
     * - nozzle.lastReading is NOT updated — historical data must not pollute current meter state
     *
     * The operator may have left since; today's credit limits do not apply to sales that already happened.
     */
    @Transactional
    public ShiftResponse backfillShift(Long pumpId, BackfillShiftRequest request, User currentUser) {
        LocalDate shiftDate = request.getShiftDate();
        validateBackfillDate(shiftDate);
        closedDayGuard.requireOpen(pumpId, shiftDate);

        // The definition is only a label and time range for backfill; it need not have been active on shiftDate.
        PumpShiftDefinition shiftDef = shiftDefinitionRepository.findById(request.getShiftDefinitionId())
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.SHIFT_DEFINITION,
                        "Shift definition not found: " + request.getShiftDefinitionId()));
        if (!shiftDef.getPumpId().equals(pumpId)) {
            throw new ResourceNotFoundException(EntityType.SHIFT_DEFINITION, "Shift definition not found");
        }

        ZoneId ist = businessClock.zone();
        OffsetDateTime priceAsOf = LocalDateTime.of(shiftDate, shiftDef.getStartTime()).atZone(ist).toOffsetDateTime();
        OffsetDateTime stockAsOf = stockAsOf(shiftDate);

        applyRateOverrides(pumpId, shiftDate, priceAsOf, request.getFuelRateOverrides(), currentUser);

        DispensaryUnit du = duRepository.findById(request.getDuId())
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.DISPENSARY_UNIT,
                        "Dispensary Unit not found: " + request.getDuId()));
        if (!du.getPumpId().equals(pumpId)) {
            throw new ResourceNotFoundException(EntityType.DISPENSARY_UNIT, "Dispensary Unit not found");
        }

        User operator = lifecycleSupportService.findOperatorOfPumpIncludingInactive(request.getOperatorId(), pumpId);

        List<BackfillShiftRequest.NozzleReadingRequest> nozzleReadings = request.getNozzleReadings();
        lifecycleSupportService.rejectDuplicateNozzles(nozzleReadings.stream()
                .map(BackfillShiftRequest.NozzleReadingRequest::nozzleId)
                .toList());
        List<Nozzle> nozzles = loadAndValidateNozzles(du, shiftDef, shiftDate, nozzleReadings);
        Map<FuelType, BigDecimal> priceByFuelType = findHistoricalPrices(pumpId, shiftDate, priceAsOf, nozzles);
        Map<Long, Nozzle> nozzleById = nozzles.stream().collect(Collectors.toMap(Nozzle::getId, Function.identity()));
        Map<Long, Long> tankIdByNozzleId = tanksAsOf(nozzles, priceAsOf);
        rejectShiftBeforeLastDipCheck(tankIdByNozzleId.values(), priceAsOf, shiftDate);

        fuelDeductionService.lockTanksForDeduction(pumpId,
                tankIdByNozzleId.values().stream().filter(Objects::nonNull).toList(),
                nozzles.stream().filter(nozzle -> tankIdByNozzleId.get(nozzle.getId()) == null).map(Nozzle::getFuelType).toList());
        requireStockAvailable(pumpId, shiftDate, stockAsOf, nozzleReadings.stream()
                .map(nr -> new StockNeed(tankIdByNozzleId.get(nr.nozzleId()), nozzleById.get(nr.nozzleId()).getFuelType(),
                        nr.closingReading().subtract(nr.openingReading()).subtract(nr.testLitresOrZero())))
                .toList());

        Shift shift = shiftRepository.save(buildBackfilledShift(pumpId, du, operator, shiftDef, shiftDate, request, currentUser));
        Long shiftId = shift.getId();

        shiftNozzleRepository.saveAll(nozzles.stream()
                .map(nozzle -> ShiftNozzle.builder().shiftId(shiftId).nozzleId(nozzle.getId()).build())
                .toList());

        BigDecimal totalAmountDue = persistReadingsAndDeduct(
                shiftId, pumpId, stockAsOf, nozzleReadings, nozzleById, tankIdByNozzleId, priceByFuelType);
        List<ShiftFuelReading> savedReadings = fuelReadingRepository.findByShiftId(shiftId);
        lifecycleSupportService.requireConfirmationForLitresAboveTankCapacity(savedReadings, request.isLargeLitresConfirmed());
        testLitresService.requireNoteAndAuditAboveMax(pumpId, shiftId, savedReadings, request.getTestLitresNote(), currentUser);
        List<CloseShiftRequest.CreditEntryRequest> creditEntries = lifecycleSupportService.validateCloseCreditEntries(
                shiftId, request.getCreditTotal(), request.getCreditEntries(), null);
        applyDiscrepancy(shift, request, totalAmountDue);
        shift = shiftRepository.save(shift);
        shiftDiscrepancyAlert.notifyIfAboveAlertThreshold(shift);

        if (!creditEntries.isEmpty()) {
            lifecycleSupportService.persistHistoricalCreditEntries(shiftId, pumpId, shiftDate, creditEntries, currentUser);
        }

        if (safeLedgerCovers(pumpId, shiftDate)) {
            lifecycleSupportService.createCashCollectionEvent(shift, currentUser, nozzles);
        }
        autoSettleBackfilledDigitalPayments(pumpId, shiftId, shiftDate, request, currentUser);
        balanceSheetStalenessService.markSheetsOfShiftStale(pumpId, shiftDate, shiftDef.getId(),
                StaleReasons.shiftBackfilled(shiftId));

        log.info("Shift {} backfilled by {}: du={}, operator={}, date={}, definition='{}', totalDue={}, status={}",
                shiftId, currentUser.getId(), du.getId(), operator.getId(),
                shiftDate, shiftDef.getName(), totalAmountDue, shift.getStatus());

        List<ShiftCreditEntry> savedEntries = creditEntryRepository.findByShiftId(shiftId);
        List<ShiftFuelReading> finalReadings = fuelReadingRepository.findByShiftId(shiftId);
        return shiftReadModelService.toResponse(shift, du, nozzles, operator, currentUser.getFullName(), finalReadings, savedEntries);
    }

    private void validateBackfillDate(LocalDate shiftDate) {
        LocalDate today = businessClock.today();
        if (!shiftDate.isBefore(today)) {
            throw new BusinessException(ErrorCodes.BACKFILL_DATE_NOT_BEFORE_TODAY, Map.of(),
                    "Backfill shift date must be before today. Use the normal shift flow for today's shifts.");
        }
        if (shiftDate.isBefore(today.minusDays(365))) {
            throw new BusinessException(ErrorCodes.BACKFILL_DATE_TOO_OLD, Map.of("shiftDate", shiftDate.toString()),
                    "Backfill is only supported for shifts within the last 365 days. " +
                    "The provided date " + shiftDate + " is too far in the past.");
        }
    }

    /**
     * Neighbouring shifts on the nozzle around a backfill's start: where the shift before it closed and where the one
     * after it opened, so the readings typed in can sit between them.
     */
    @Transactional(readOnly = true)
    public BackfillNeighbourReadingsResponse neighbourReadings(Long pumpId, Long nozzleId, LocalDate shiftDate,
                                                               Long shiftDefinitionId) {
        PumpShiftDefinition shiftDef = shiftDefinitionRepository.findById(shiftDefinitionId)
                .filter(found -> found.getPumpId().equals(pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.SHIFT_DEFINITION, "Shift definition not found"));
        Nozzle nozzle = nozzleRepository.findById(nozzleId)
                .filter(found -> duRepository.findById(found.getDuId()).map(du -> du.getPumpId().equals(pumpId)).orElse(false))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.NOZZLE, "Nozzle not found"));
        OffsetDateTime shiftStart = LocalDateTime.of(shiftDate, shiftDef.getStartTime()).atZone(businessClock.zone())
                .toOffsetDateTime();
        Optional<Object[]> previous = fuelReadingRepository
                .findReadingsOfNozzleStartedBefore(nozzle.getId(), shiftStart, PageRequest.of(0, 1)).stream().findFirst();
        Optional<Object[]> next = fuelReadingRepository
                .findReadingsOfNozzleStartedAfter(nozzle.getId(), shiftStart, PageRequest.of(0, 1)).stream().findFirst();
        return new BackfillNeighbourReadingsResponse(
                previous.map(row -> ((ShiftFuelReading) row[0]).getEndReading()).orElse(null),
                previous.map(row -> (LocalDate) row[1]).orElse(null),
                next.map(row -> ((ShiftFuelReading) row[0]).getStartReading()).orElse(null),
                next.map(row -> (LocalDate) row[1]).orElse(null));
    }

    /**
     * Deducts an amended backfilled shift again from the stock there was on its date, never from deliveries that came
     * later. The caller has put the shift's earlier draw back and locked the tanks.
     */
    public void deductAmendedShift(Shift shift, List<ShiftFuelReading> readings) {
        OffsetDateTime stockAsOf = stockAsOf(shift.getShiftDate());
        requireStockAvailable(shift.getPumpId(), shift.getShiftDate(), stockAsOf, readings.stream()
                .map(reading -> new StockNeed(reading.getTankId(), reading.getFuelType(), reading.getUnitsSold()))
                .toList());
        for (ShiftFuelReading reading : readings) {
            if (reading.getUnitsSold().signum() > 0) {
                fuelDeductionService.deductForBackfill(shift.getId(), shift.getPumpId(), reading.getFuelType(),
                        reading.getTankId(), reading.getUnitsSold(), stockAsOf);
            }
            reading.setStockShortfallLitres(ZERO);
        }
    }

    private OffsetDateTime stockAsOf(LocalDate shiftDate) {
        return shiftDate.plusDays(1).atStartOfDay(businessClock.zone()).toOffsetDateTime();
    }

    /**
     * The tank each nozzle drew from on the shift's date. Nozzle-to-tank changes are not kept as history, so the tank
     * recorded on the nozzle's latest earlier shift stands for it; with no earlier shift, the nozzle's current tank.
     */
    private Map<Long, Long> tanksAsOf(List<Nozzle> nozzles, OffsetDateTime shiftStart) {
        Map<Long, Long> tankIdByNozzleId = new HashMap<>();
        for (Nozzle nozzle : nozzles) {
            Long earlierTankId = fuelReadingRepository
                    .findReadingsOfNozzleStartedBefore(nozzle.getId(), shiftStart, PageRequest.of(0, 1)).stream()
                    .findFirst()
                    .map(row -> ((ShiftFuelReading) row[0]).getTankId())
                    .orElse(null);
            tankIdByNozzleId.put(nozzle.getId(), earlierTankId != null ? earlierTankId : nozzle.getTankId());
        }
        return tankIdByNozzleId;
    }

    /** A dip sets the tank to what is really in it, so sales from before it are already out of its stock. */
    private void rejectShiftBeforeLastDipCheck(Collection<Long> tankIds, OffsetDateTime shiftStart,
                                               LocalDate shiftDate) {
        tankIds.stream().filter(Objects::nonNull).distinct().forEach(tankId -> dipCheckRepository
                .findFirstByTankIdOrderByCheckedAtDesc(tankId)
                .filter(dip -> shiftStart.isBefore(dip.getCheckedAt()))
                .ifPresent(dip -> {
                    String tankName = tankRepository.findById(tankId).map(tank -> tank.getTankIdentifier())
                            .orElse(String.valueOf(tankId));
                    LocalDate dipDate = dip.getCheckedAt().atZoneSameInstant(businessClock.zone()).toLocalDate();
                    throw new BusinessException(ErrorCodes.BACKFILL_BEFORE_LAST_DIP_CHECK,
                            Map.of("tankName", tankName, "dipDate", dipDate.toString(), "shiftDate", shiftDate.toString()),
                            "Tank '" + tankName + "' was dipped on " + dipDate + " and its stock was set to the measured "
                                    + "litres then. A shift dated " + shiftDate + " would take its sales off that stock a "
                                    + "second time, so it cannot be backfilled.");
                }));
    }

    /**
     * The bag cash of a backfilled shift enters the safe on the shift date, as at a live close, unless the shift is
     * older than the safe's opening balance: that counted float already holds the cash of earlier days.
     */
    private boolean safeLedgerCovers(Long pumpId, LocalDate shiftDate) {
        return cashEventRepository.findByPumpIdAndEventTypeOrderByEventDateDescCreatedAtDesc(
                        pumpId, CashEventType.OPENING_BALANCE, PageRequest.of(0, 10)).stream()
                .filter(event -> event.getReversedAt() == null)
                .findFirst()
                .map(CashEvent::getEventDate)
                .map(openedOn -> !shiftDate.isBefore(openedOn))
                .orElse(true);
    }

    /**
     * Saves each override as a historical price effective from the start of shiftDate, unless a price is already
     * in force at the shift start. A differing override would be silently ignored, so it is refused instead.
     */
    private void applyRateOverrides(Long pumpId, LocalDate shiftDate, OffsetDateTime priceAsOf,
                                    Map<String, BigDecimal> fuelRateOverrides, User currentUser) {
        if (fuelRateOverrides == null || fuelRateOverrides.isEmpty()) {
            return;
        }
        ZoneId ist = businessClock.zone();
        OffsetDateTime rateEffectiveFrom = shiftDate.atStartOfDay(ist).toOffsetDateTime();
        for (Map.Entry<String, BigDecimal> entry : fuelRateOverrides.entrySet()) {
            FuelType fuelType;
            try {
                fuelType = FuelType.valueOf(entry.getKey());
            } catch (IllegalArgumentException e) {
                throw new BusinessException(ErrorCodes.BACKFILL_INVALID_FUEL_TYPE,
                        Map.of("fuelType", String.valueOf(entry.getKey())),
                        "Invalid fuel type in fuelRateOverrides: " + entry.getKey());
            }
            BigDecimal rate = entry.getValue();
            if (rate == null || rate.compareTo(ZERO) <= 0) {
                throw new BusinessException(ErrorCodes.BACKFILL_FUEL_RATE_NOT_POSITIVE,
                        Map.of("fuelTypeCode", fuelType.name()),
                        "Fuel rate for " + fuelType + " must be greater than zero.");
            }
            Optional<GlobalFuelPrice> recordedPrice = fuelPriceRepository
                    .findFirstByPumpIdAndFuelTypeAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                            pumpId, fuelType, priceAsOf);
            if (recordedPrice.isPresent()) {
                if (recordedPrice.get().getPricePerUnit().compareTo(rate) != 0) {
                    throw new BusinessException(ErrorCodes.BACKFILL_RATE_CONFLICTS_WITH_PRICE, Map.of("fuelTypeCode", fuelType.name(),
                                    "recordedPrice", recordedPrice.get().getPricePerUnit().toPlainString(),
                                    "effectiveDate", recordedPrice.get().getEffectiveFrom().atZoneSameInstant(ist).toLocalDate().toString(),
                                    "shiftDate", shiftDate.toString(), "rate", rate.toPlainString()),
                            "A " + fuelType + " price of ₹" + recordedPrice.get().getPricePerUnit().toPlainString() +
                            " (effective " + recordedPrice.get().getEffectiveFrom().atZoneSameInstant(ist).toLocalDate() +
                            ") already applies to " + shiftDate + ". The entered rate ₹" + rate.toPlainString() +
                            " would not be used. Remove the rate override, or correct the price history first.");
                }
                continue;
            }
            fuelPriceRepository.save(GlobalFuelPrice.builder()
                    .pumpId(pumpId)
                    .fuelType(fuelType)
                    .pricePerUnit(rate.setScale(2, RoundingMode.HALF_UP))
                    .effectiveFrom(rateEffectiveFrom)
                    .setByUserId(currentUser.getId())
                    .build());
            log.info("Backfill: saved historical fuel rate pump={}, fuelType={}, rate={}, effectiveFrom={}",
                    pumpId, fuelType, rate, rateEffectiveFrom);
        }
    }

    private List<Nozzle> loadAndValidateNozzles(DispensaryUnit du, PumpShiftDefinition shiftDef, LocalDate shiftDate,
                                                List<BackfillShiftRequest.NozzleReadingRequest> nozzleReadings) {
        List<Nozzle> nozzles = new ArrayList<>();
        for (BackfillShiftRequest.NozzleReadingRequest nr : nozzleReadings) {
            Nozzle nozzle = nozzleRepository.findById(nr.nozzleId())
                    .orElseThrow(() -> new ResourceNotFoundException(EntityType.NOZZLE,
                            "Nozzle not found: " + nr.nozzleId()));

            if (!nozzle.getDuId().equals(du.getId())) {
                throw new BusinessException(ErrorCodes.NOZZLE_NOT_IN_DU,
                        Map.of("nozzleNumber", nozzle.getNozzleNumber(), "duName", du.getName()),
                        "Nozzle #" + nozzle.getNozzleNumber() + " does not belong to DU '" + du.getName() + "'.");
            }
            if (nr.closingReading().compareTo(nr.openingReading()) < 0) {
                throw new BusinessException(ErrorCodes.BACKFILL_CLOSING_READING_BELOW_OPENING, Map.of("closingReading", nr.closingReading().toPlainString(),
                                "openingReading", nr.openingReading().toPlainString(), "nozzleNumber", nozzle.getNozzleNumber()),
                        "Closing reading (" + nr.closingReading() + ") cannot be less than opening reading (" +
                        nr.openingReading() + ") for nozzle #" + nozzle.getNozzleNumber() +
                        ". Meter rollover is not supported for backfilled shifts.");
            }
            requireWithinMeter(nozzle, nr.closingReading());
            if (shiftRepository.countForNozzleDateAndDefinition(nozzle.getId(), shiftDate, shiftDef.getId()) > 0) {
                throw new BusinessException(ErrorCodes.BACKFILL_SHIFT_ALREADY_EXISTS, Map.of("nozzleNumber", nozzle.getNozzleNumber(),
                                "shiftDate", shiftDate.toString(), "shiftName", shiftDef.getName()),
                        "A shift for nozzle #" + nozzle.getNozzleNumber() +
                        " on " + shiftDate + " under '" + shiftDef.getName() + "' already exists.");
            }
            rejectOverlappingShift(nozzle, nr.openingReading(), nr.closingReading());
            nozzles.add(nozzle);
        }
        return nozzles;
    }

    private static void requireWithinMeter(Nozzle nozzle, BigDecimal closingReading) {
        if (closingReading.compareTo(nozzle.getMaxMeterValue()) > 0) {
            throw new BusinessException(ErrorCodes.END_READING_ABOVE_METER_MAX,
                    Map.of("endReading", closingReading.toPlainString(), "maxMeter", nozzle.getMaxMeterValue().toPlainString(),
                            "fuelTypeCode", nozzle.getFuelType().name()),
                    "End reading " + closingReading.toPlainString() + " exceeds the maximum meter value of "
                            + nozzle.getMaxMeterValue().toPlainString() + " for the " + nozzle.getFuelType() + " nozzle. "
                            + "Please verify the meter reading.");
        }
    }

    /** A meter passes each reading once, so two shifts on a nozzle can never share any part of their ranges. */
    private void rejectOverlappingShift(Nozzle nozzle, BigDecimal opening, BigDecimal closing) {
        fuelReadingRepository.findReadingsOfNozzleSharingRange(nozzle.getId(), opening, closing).stream()
                .findFirst()
                .ifPresent(other -> {
                    LocalDate otherDate = shiftRepository.findById(other.getShiftId()).map(Shift::getShiftDate).orElse(null);
                    String otherEnd = other.getEndReading() != null ? other.getEndReading().toPlainString() : "—";
                    throw new BusinessException(ErrorCodes.BACKFILL_READINGS_OVERLAP_SHIFT,
                            Map.of("openingReading", opening.toPlainString(), "closingReading", closing.toPlainString(),
                                    "nozzleNumber", nozzle.getNozzleNumber(), "shiftId", other.getShiftId(),
                                    "shiftDate", String.valueOf(otherDate),
                                    "otherOpeningReading", other.getStartReading().toPlainString(),
                                    "otherClosingReading", otherEnd),
                            "Readings " + opening.toPlainString() + "–" + closing.toPlainString() + " for nozzle #"
                                    + nozzle.getNozzleNumber() + " overlap shift #" + other.getShiftId() + " on " + otherDate
                                    + ", which ran from " + other.getStartReading().toPlainString() + " to " + otherEnd
                                    + ". A meter can only pass each reading once; check the readings and the date.");
                });
    }

    private Map<FuelType, BigDecimal> findHistoricalPrices(Long pumpId, LocalDate shiftDate, OffsetDateTime priceAsOf,
                                                           List<Nozzle> nozzles) {
        Map<FuelType, BigDecimal> priceByFuelType = new HashMap<>();
        for (Nozzle nozzle : nozzles) {
            priceByFuelType.computeIfAbsent(nozzle.getFuelType(), fuelType -> fuelPriceRepository
                    .findFirstByPumpIdAndFuelTypeAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                            pumpId, fuelType, priceAsOf)
                    .map(GlobalFuelPrice::getPricePerUnit)
                    .orElseThrow(() -> new BusinessException(ErrorCodes.BACKFILL_NO_FUEL_PRICE,
                            Map.of("fuelTypeCode", fuelType.name(), "shiftDate", shiftDate.toString()),
                            "No fuel price found for " + fuelType + " on or before " + shiftDate +
                            ". Please set the historical price before backfilling this shift.")));
        }
        return priceByFuelType;
    }

    /**
     * Fails before anything is saved when a tank (or, for unmapped nozzles, a fuel type) did not have enough
     * stock delivered on or before shiftDate.
     */
    private void requireStockAvailable(Long pumpId, LocalDate shiftDate, OffsetDateTime stockAsOf, List<StockNeed> needs) {
        Map<StockScope, BigDecimal> unitsSoldByScope = new LinkedHashMap<>();
        Map<StockScope, FuelType> fuelTypeByScope = new HashMap<>();
        for (StockNeed need : needs) {
            if (need.litres().compareTo(ZERO) <= 0) continue;
            StockScope scope = need.tankId() != null
                    ? new StockScope(need.tankId(), null)
                    : new StockScope(null, need.fuelType());
            unitsSoldByScope.merge(scope, need.litres(), BigDecimal::add);
            fuelTypeByScope.put(scope, need.fuelType());
        }

        for (Map.Entry<StockScope, BigDecimal> entry : unitsSoldByScope.entrySet()) {
            StockScope scope = entry.getKey();
            BigDecimal needed = entry.getValue();
            FuelType fuelType = fuelTypeByScope.get(scope);
            BigDecimal available = fuelDeductionService.availableStockAsOf(pumpId, fuelType, scope.tankId(), stockAsOf);
            if (needed.compareTo(available) > 0) {
                throw new BusinessException(ErrorCodes.BACKFILL_INSUFFICIENT_STOCK, Map.of("fuelTypeCode", fuelType.name(), "shiftDate", shiftDate.toString(),
                                "litresNeeded", needed.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                                "litresAvailable", available.setScale(2, RoundingMode.HALF_UP).toPlainString()),
                        "Insufficient " + fuelType.name() + " stock for backfill on " + shiftDate +
                        ": shift needs " + needed.setScale(2, RoundingMode.HALF_UP) +
                        " L but only " + available.setScale(2, RoundingMode.HALF_UP) +
                        " L was delivered on or before " + shiftDate +
                        ". Record a tanker delivery for this date before backfilling this shift.");
            }
        }
    }

    private Shift buildBackfilledShift(Long pumpId, DispensaryUnit du, User operator, PumpShiftDefinition shiftDef,
                                       LocalDate shiftDate, BackfillShiftRequest request, User currentUser) {
        ZoneId ist = businessClock.zone();
        OffsetDateTime actualStartTime = LocalDateTime.of(shiftDate, shiftDef.getStartTime()).atZone(ist).toOffsetDateTime();
        return Shift.builder()
                .pumpId(pumpId)
                .duId(du.getId())
                .operatorId(operator.getId())
                .openedByUserId(currentUser.getId())
                .closedByUserId(currentUser.getId())
                .shiftDefinitionId(shiftDef.getId())
                .shiftName(shiftDef.getName())
                .isNightShift(shiftDef.isNightShift())
                .shiftDate(shiftDate)
                .actualStartTime(actualStartTime)
                .actualEndTime(shiftDef.scheduledEnd(shiftDate, ist))
                .cashCollected(request.getCashCollected())
                .upiCollected(request.getUpiCollected())
                .cardCollected(request.getCardCollected())
                .fleetCardCollected(request.getFleetCardCollected())
                .creditTotal(request.getCreditTotal())
                .discrepancyReason(request.getDiscrepancyReason())
                .isOverdueFlag(false)
                .isBackfilled(true)
                .status(ShiftStatus.CLOSED_BALANCED)
                .build();
    }

    /** Saves one reading per nozzle, deducts its litres from inventory and returns the total amount due. */
    private BigDecimal persistReadingsAndDeduct(Long shiftId, Long pumpId, OffsetDateTime stockAsOf,
                                                List<BackfillShiftRequest.NozzleReadingRequest> nozzleReadings,
                                                Map<Long, Nozzle> nozzleById, Map<Long, Long> tankIdByNozzleId,
                                                Map<FuelType, BigDecimal> priceByFuelType) {
        BigDecimal totalAmountDue = ZERO;
        List<ShiftFuelReading> readings = new ArrayList<>();
        for (BackfillShiftRequest.NozzleReadingRequest nr : nozzleReadings) {
            Nozzle nozzle = nozzleById.get(nr.nozzleId());
            BigDecimal historicalPrice = priceByFuelType.get(nozzle.getFuelType());
            BigDecimal meterLitres = nr.closingReading().subtract(nr.openingReading()).setScale(3, RoundingMode.HALF_UP);
            ShiftFuelReading reading = ShiftFuelReading.builder()
                    .shiftId(shiftId)
                    .nozzleId(nozzle.getId())
                    .fuelType(nozzle.getFuelType())
                    .tankId(tankIdByNozzleId.get(nozzle.getId()))
                    .startReading(nr.openingReading())
                    .endReading(nr.closingReading())
                    .priceSnapshot(historicalPrice)
                    .build();
            BigDecimal testLitres = ShiftTestLitresService.validTestLitres(reading, nr.testLitres(), meterLitres);
            BigDecimal unitsSold = meterLitres.subtract(testLitres);
            reading.setTestLitres(testLitres);
            reading.setUnitsSold(unitsSold);
            reading.setSalesAmount(unitsSold.multiply(historicalPrice));
            readings.add(reading);

            if (unitsSold.compareTo(ZERO) > 0) {
                fuelDeductionService.deductForBackfill(
                        shiftId, pumpId, nozzle.getFuelType(), tankIdByNozzleId.get(nozzle.getId()), unitsSold, stockAsOf);
                totalAmountDue = totalAmountDue.add(unitsSold.multiply(historicalPrice));
            }
        }
        fuelReadingRepository.saveAll(readings);
        // Credit sales are already inside the meter-based amount; adding creditTotal would double count them.
        return totalAmountDue.setScale(2, RoundingMode.HALF_UP);
    }

    /** Collections are compared with the due amount as at a live close: rounding tolerance first, then escalation. */
    private void applyDiscrepancy(Shift shift, BackfillShiftRequest request, BigDecimal totalAmountDue) {
        BigDecimal totalCollected = request.getCashCollected()
                .add(request.getUpiCollected())
                .add(request.getCardCollected())
                .add(request.getFleetCardCollected())
                .add(request.getCreditTotal());
        ShiftLifecycleSupportService.ClosingSummary summary =
                lifecycleSupportService.summariseCollections(shift.getPumpId(), totalAmountDue, totalCollected);
        if (summary.getDiscrepancyType() != null
                && (request.getDiscrepancyReason() == null || request.getDiscrepancyReason().isBlank())) {
            throw new BusinessException(ErrorCodes.DISCREPANCY_REASON_REQUIRED, Map.of("expectedAmount", summary.getTotalDue().toPlainString(),
                            "collectedAmount", summary.getTotalCollected().toPlainString()),
                    "A discrepancy reason is required when the collected amount does not match the expected amount. " +
                    "Expected: ₹" + summary.getTotalDue() + ", Collected: ₹" + summary.getTotalCollected() + ".");
        }

        shift.setTotalAmountDue(summary.getTotalDue());
        shift.setRoundingAdjustment(summary.getRoundingAdjustment());
        shift.setDiscrepancyAmount(summary.getDiscrepancyAmount().signum() > 0 ? summary.getDiscrepancyAmount() : null);
        shift.setDiscrepancyType(summary.getDiscrepancyType());
        shift.setStatus(lifecycleSupportService.escalateStatusIfNeeded(summary.getStatus(), summary.getDiscrepancyAmount(),
                shift.getPumpId()));
    }

    /**
     * Backfilled digital payments already reached the bank, so they are recorded as settled on the shift date
     * and never inflate the live wallet pending balance.
     */
    private void autoSettleBackfilledDigitalPayments(Long pumpId, Long shiftId, LocalDate shiftDate,
                                                     BackfillShiftRequest request, User actor) {
        Map<SettlementPaymentType, BigDecimal> amountByType = new LinkedHashMap<>();
        amountByType.put(SettlementPaymentType.UPI, request.getUpiCollected());
        amountByType.put(SettlementPaymentType.CARD, request.getCardCollected());
        amountByType.put(SettlementPaymentType.FLEET_CARD, request.getFleetCardCollected());

        amountByType.forEach((type, amount) -> {
            if (amount == null || amount.compareTo(ZERO) <= 0) return;

            settlementRepository.save(PaymentSettlement.builder()
                    .pumpId(pumpId)
                    .paymentType(type)
                    .settlementDate(shiftDate)
                    .amountReceived(amount.setScale(2, RoundingMode.HALF_UP))
                    .notes("Auto-settled from backfilled shift #" + shiftId)
                    .recordedByUserId(actor.getId())
                    .build());
            log.info("Auto-settled backfilled {} payment: pump={}, shiftId={}, amount={}, date={}",
                    type, pumpId, shiftId, amount, shiftDate);
        });
    }
}
