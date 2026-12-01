package com.ppms.report;

import com.ppms.adjustment.FuelDipEntryRepository;
import com.ppms.common.time.BusinessClock;
import com.ppms.expense.ExpenseApprovalStatus;
import com.ppms.expense.PumpExpense;
import com.ppms.expense.PumpExpenseRepository;
import com.ppms.fuel.FuelType;
import com.ppms.settlement.PaymentSettlementRepository;
import com.ppms.settlement.SettlementChargebackRepository;
import com.ppms.inventory.DipCheckRepository;
import com.ppms.inventory.FuelCostAdjustment;
import com.ppms.inventory.FuelCostAdjustmentRepository;
import com.ppms.inventory.InventoryLot;
import com.ppms.inventory.InventoryLotRepository;
import com.ppms.inventory.LotConsumption;
import com.ppms.inventory.LotConsumptionRepository;
import com.ppms.inventory.TankerDelivery;
import com.ppms.inventory.TankerDeliveryRepository;
import com.ppms.credit.CreditAdjustmentRepository;
import com.ppms.payroll.PayrollRepository;
import com.ppms.shift.Shift;
import com.ppms.shift.ShiftFuelReading;
import com.ppms.shift.ShiftFuelReadingRepository;
import com.ppms.shift.ShiftRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProfitLossReportService {

    private final ShiftRepository shiftRepository;
    private final ShiftFuelReadingRepository fuelReadingRepository;
    private final LotConsumptionRepository lotConsumptionRepository;
    private final InventoryLotRepository inventoryLotRepository;
    private final TankerDeliveryRepository tankerDeliveryRepository;
    private final BusinessClock businessClock;
    private final PumpExpenseRepository expenseRepository;
    private final PaymentSettlementRepository settlementRepository;
    private final PayrollRepository payrollRepository;
    private final CreditAdjustmentRepository creditAdjustmentRepository;
    private final SettlementChargebackRepository chargebackRepository;
    private final BalanceSheetSupportService supportService;
    private final BalanceSheetInputsCollector inputs;
    private final FuelDipEntryRepository fuelDipEntryRepository;
    private final DipCheckRepository dipCheckRepository;
    private final FuelCostAdjustmentRepository costAdjustmentRepository;

    private record CostOfGoods(Map<FuelType, BigDecimal> totalByFuel,
                               Map<FuelType, List<ProfitLossReport.LotCostLine>> lotLinesByFuel) {}

    private record LotPrice(Long lotId, BigDecimal costPricePerUnit) {}

    /**
     * Revenue is each closed shift reading's litres priced per price segment; cost of goods is quantity
     * consumed × lot cost for those shifts, DIP adjustments included because they are real stock loss. Amounts are
     * summed unrounded and rounded once per line and total, as the balance sheet does. The net adds counter product
     * margin and the dip and drain result, like the DAY sheet, and deducts the period costs. Credit-note cost
     * adjustments dated in the range are added to cost of goods.
     */
    public ProfitLossReport buildProfitLossReport(Long pumpId, LocalDate from, LocalDate to) {
        List<Shift> shifts = shiftRepository.findClosedShiftsByDateRange(pumpId, from, to);
        List<Long> shiftIds = shifts.stream().map(Shift::getId).toList();

        List<ShiftFuelReading> readings = shiftIds.isEmpty()
                ? List.of()
                : fuelReadingRepository.findByShiftIdIn(shiftIds);
        List<LotConsumption> consumptions = shiftIds.isEmpty()
                ? List.of()
                : lotConsumptionRepository.findByShiftIdIn(shiftIds);

        Map<Long, LocalDate> dateByShiftId = shifts.stream().collect(Collectors.toMap(Shift::getId, Shift::getShiftDate));
        Map<FuelType, BigDecimal> revenueByFuel = new EnumMap<>(FuelType.class);
        Map<FuelType, BigDecimal> unitsSoldByFuel = new EnumMap<>(FuelType.class);
        Map<LocalDate, BigDecimal> revenueByDay = new TreeMap<>();
        for (ShiftFuelReading reading : readings) {
            if (reading.getUnitsSold() == null) continue;
            BigDecimal revenue = reading.amountDue();
            revenueByFuel.merge(reading.getFuelType(), revenue, BigDecimal::add);
            unitsSoldByFuel.merge(reading.getFuelType(), reading.getUnitsSold(), BigDecimal::add);
            revenueByDay.merge(dateByShiftId.get(reading.getShiftId()), revenue, BigDecimal::add);
        }

        List<FuelCostAdjustment> costAdjustments = costAdjustmentRepository.findByPumpIdAndAdjustmentDateBetween(pumpId, from, to);
        CostOfGoods costOfGoods = costOfGoods(consumptions);
        costAdjustments.forEach(adjustment ->
                costOfGoods.totalByFuel().merge(adjustment.getFuelType(), adjustment.getAmount(), BigDecimal::add));
        Map<LocalDate, BigDecimal> cogsByDay = cogsByDay(consumptions, dateByShiftId);
        costAdjustments.forEach(adjustment ->
                cogsByDay.merge(adjustment.getAdjustmentDate(), adjustment.getAmount(), BigDecimal::add));
        List<ProfitLossReport.FuelLine> lines = fuelLines(revenueByFuel, unitsSoldByFuel, costOfGoods);
        BigDecimal totalRevenue = sum(revenueByFuel.values()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalCogs = sum(costOfGoods.totalByFuel().values()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossProfit = totalRevenue.subtract(totalCogs);
        BalanceSheetDetailResponse.ProductSalesSummary products = supportService.buildProductSalesSummary(pumpId, from, to);
        BigDecimal productRevenue = products != null ? products.getTotalRevenue() : BigDecimal.ZERO.setScale(2);
        BigDecimal productCost = products != null ? products.getTotalCogs() : BigDecimal.ZERO.setScale(2);
        BigDecimal productGrossProfit = productRevenue.subtract(productCost);
        BigDecimal dipNetAmount = dipNetAmount(pumpId, from, to);

        BigDecimal cash = total(shifts, Shift::getCashCollected);
        BigDecimal upi = total(shifts, Shift::getUpiCollected);
        BigDecimal card = total(shifts, Shift::getCardCollected);
        BigDecimal credit = total(shifts, Shift::getCreditTotal);
        BigDecimal fleetCard = total(shifts, Shift::getFleetCardCollected);
        BigDecimal approvedExpenses = approvedExpenses(pumpId, from, to);
        BigDecimal bankCharges = settlementRepository.sumChargesByPumpIdAndSettlementDateBetween(pumpId, from, to)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal payrollPaid = payrollRepository.sumPayPaidBetween(pumpId, from, to).setScale(2, RoundingMode.HALF_UP);
        BigDecimal badDebtWrittenOff = creditAdjustmentRepository.sumWrittenOffBetween(pumpId, from, to)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal chargebacks = chargebackRepository.sumAmountBetween(pumpId, from, to).setScale(2, RoundingMode.HALF_UP);

        BigDecimal netOperatingProfit = new NetProfit(grossProfit, productGrossProfit, dipNetAmount, approvedExpenses,
                payrollPaid, bankCharges, chargebacks, badDebtWrittenOff).amount();

        return new ProfitLossReport(pumpId, from, to, shifts.size(),
                shiftRepository.countAutoClosedShiftsByDateRange(pumpId, from, to),
                totalRevenue,
                totalCogs,
                grossProfit,
                productRevenue, productCost, productGrossProfit, dipNetAmount,
                cash, upi, card, credit, fleetCard,
                cash.add(upi).add(card).add(fleetCard).add(credit),
                approvedExpenses, bankCharges, payrollPaid, badDebtWrittenOff, chargebacks,
                netOperatingProfit,
                lines, dayLines(revenueByDay, cogsByDay));
    }

    /** Drains and dip check variances of the period, valued as on the DAY balance sheet. */
    private BigDecimal dipNetAmount(Long pumpId, LocalDate from, LocalDate to) {
        List<DipPlLineResponse> entries = supportService.buildDipPlEntries(pumpId,
                fuelDipEntryRepository.findByPumpIdAndDipDateBetween(pumpId, from, to),
                dipCheckRepository.findByPumpIdAndCheckedAtGreaterThanEqualAndCheckedAtLessThan(pumpId,
                        businessClock.startOfDay(from), businessClock.startOfDay(to.plusDays(1))),
                inputs.tankFuelTypesFor(pumpId));
        return sum(entries.stream().map(DipPlLineResponse::getMonetaryAmount).toList()).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(Collection<BigDecimal> amounts) {
        return amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal approvedExpenses(Long pumpId, LocalDate from, LocalDate to) {
        return expenseRepository.findByPumpIdAndExpenseDateBetweenOrderByExpenseDateDescCreatedAtDesc(pumpId, from, to).stream()
                .filter(expense -> expense.getApprovalStatus() == ExpenseApprovalStatus.APPROVED)
                .map(PumpExpense::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private Map<LocalDate, BigDecimal> cogsByDay(List<LotConsumption> consumptions, Map<Long, LocalDate> dateByShiftId) {
        Map<LocalDate, BigDecimal> cogsByDay = new TreeMap<>();
        for (LotConsumption consumption : consumptions) {
            LocalDate day = dateByShiftId.get(consumption.getShiftId());
            if (day == null) continue;
            cogsByDay.merge(day, consumption.getQuantityConsumed().multiply(consumption.getCostPricePerUnit()), BigDecimal::add);
        }
        return cogsByDay;
    }

    private static List<ProfitLossReport.DayLine> dayLines(Map<LocalDate, BigDecimal> revenueByDay,
                                                           Map<LocalDate, BigDecimal> cogsByDay) {
        TreeMap<LocalDate, BigDecimal> days = new TreeMap<>(revenueByDay);
        cogsByDay.keySet().forEach(day -> days.putIfAbsent(day, BigDecimal.ZERO));
        return days.entrySet().stream()
                .map(day -> {
                    BigDecimal revenue = day.getValue().setScale(2, RoundingMode.HALF_UP);
                    BigDecimal cogs = cogsByDay.getOrDefault(day.getKey(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                    return new ProfitLossReport.DayLine(day.getKey(), revenue, cogs, revenue.subtract(cogs));
                })
                .toList();
    }

    private BigDecimal total(List<Shift> shifts, Function<Shift, BigDecimal> amount) {
        return shifts.stream()
                .map(amount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private CostOfGoods costOfGoods(List<LotConsumption> consumptions) {
        Set<Long> lotIds = consumptions.stream().map(LotConsumption::getLotId).collect(Collectors.toSet());
        List<InventoryLot> lots = lotIds.isEmpty() ? List.of() : inventoryLotRepository.findAllById(lotIds);
        Map<Long, InventoryLot> lotById = lots.stream().collect(Collectors.toMap(InventoryLot::getId, l -> l));

        Set<Long> deliveryIds = lots.stream()
                .map(InventoryLot::getTankerDeliveryId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, TankerDelivery> deliveryById = deliveryIds.isEmpty()
                ? Map.of()
                : tankerDeliveryRepository.findAllById(deliveryIds).stream()
                        .collect(Collectors.toMap(TankerDelivery::getId, d -> d));

        Map<FuelType, BigDecimal> totalByFuel = new EnumMap<>(FuelType.class);
        Map<FuelType, Map<LotPrice, ProfitLossReport.LotCostLine>> lotLinesByFuel = new EnumMap<>(FuelType.class);
        for (LotConsumption consumption : consumptions) {
            InventoryLot lot = lotById.get(consumption.getLotId());
            if (lot == null) continue;

            BigDecimal cogs = consumption.getQuantityConsumed().multiply(consumption.getCostPricePerUnit());
            totalByFuel.merge(lot.getFuelType(), cogs, BigDecimal::add);

            String tankerRef;
            LocalDate deliveryDate;
            if (lot.getIsDipAdjustment() || lot.getTankerDeliveryId() == null) {
                tankerRef = "DIP Adjustment";
                deliveryDate = businessDateOf(lot.getDeliveryDate());
            } else {
                TankerDelivery delivery = deliveryById.get(lot.getTankerDeliveryId());
                tankerRef = delivery != null ? delivery.getInvoiceReference() : "—";
                deliveryDate = businessDateOf(delivery != null ? delivery.getDeliveryDate() : lot.getDeliveryDate());
            }

            lotLinesByFuel.computeIfAbsent(lot.getFuelType(), k -> new LinkedHashMap<>())
                    .merge(new LotPrice(lot.getId(), consumption.getCostPricePerUnit()),
                            new ProfitLossReport.LotCostLine(lot.getId(), tankerRef, deliveryDate,
                                    consumption.getCostPricePerUnit(), consumption.getQuantityConsumed(), cogs),
                            ProfitLossReportService::combine);
        }
        Map<FuelType, List<ProfitLossReport.LotCostLine>> linesByFuel = new EnumMap<>(FuelType.class);
        lotLinesByFuel.forEach((fuelType, lines) -> linesByFuel.put(fuelType, lines.values().stream()
                .map(line -> new ProfitLossReport.LotCostLine(line.lotId(), line.tankerReference(), line.deliveryDate(),
                        line.costPricePerUnit(), line.quantityConsumed(), line.lotCost().setScale(2, RoundingMode.HALF_UP)))
                .toList()));
        return new CostOfGoods(totalByFuel, linesByFuel);
    }

    private static ProfitLossReport.LotCostLine combine(ProfitLossReport.LotCostLine first,
                                                        ProfitLossReport.LotCostLine second) {
        return new ProfitLossReport.LotCostLine(first.lotId(), first.tankerReference(), first.deliveryDate(),
                first.costPricePerUnit(), first.quantityConsumed().add(second.quantityConsumed()),
                first.lotCost().add(second.lotCost()));
    }

    private List<ProfitLossReport.FuelLine> fuelLines(Map<FuelType, BigDecimal> revenueByFuel,
                                                      Map<FuelType, BigDecimal> unitsSoldByFuel,
                                                      CostOfGoods costOfGoods) {
        List<ProfitLossReport.FuelLine> lines = new ArrayList<>();
        for (FuelType fuelType : FuelType.values()) {
            BigDecimal revenue = revenueByFuel.getOrDefault(fuelType, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            BigDecimal cogs = costOfGoods.totalByFuel().getOrDefault(fuelType, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            if (revenue.compareTo(BigDecimal.ZERO) == 0 && cogs.compareTo(BigDecimal.ZERO) == 0) continue;

            BigDecimal units = unitsSoldByFuel.getOrDefault(fuelType, BigDecimal.ZERO);
            BigDecimal marginPerUnit = units.compareTo(BigDecimal.ZERO) == 0
                    ? null
                    : revenue.subtract(cogs).divide(units, 2, RoundingMode.HALF_UP);

            lines.add(new ProfitLossReport.FuelLine(fuelType.name(), revenue, cogs, revenue.subtract(cogs),
                    marginPerUnit, costOfGoods.lotLinesByFuel().getOrDefault(fuelType, List.of())));
        }
        return lines;
    }

    private LocalDate businessDateOf(OffsetDateTime moment) {
        return moment.atZoneSameInstant(businessClock.zone()).toLocalDate();
    }
}
