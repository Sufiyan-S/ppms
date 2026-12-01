package com.ppms.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.ppms.dayclose.DayClose;
import com.ppms.dayclose.DayCloseRepository;
import com.ppms.dayclose.DayCloseStatus;
import com.ppms.shift.Shift;
import com.ppms.shift.ShiftFuelReadingRepository;
import com.ppms.shift.ShiftRepository;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.TestDates;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The pump sells petrol at ₹100/L from one 20,000 L tank whose nozzle reads 1,000; deliveries cost ₹90/L. */
class StockFlowsIntegrationTest extends ApiIntegrationTest {

    private static final LocalDate TODAY = TestDates.today();
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    @Autowired private ShortageClaimRepository claimRepository;
    @Autowired private InventoryLotRepository lotRepository;
    @Autowired private LotConsumptionRepository lotConsumptionRepository;
    @Autowired private FuelCostAdjustmentRepository costAdjustmentRepository;
    @Autowired private ShiftRepository shiftRepository;
    @Autowired private ShiftFuelReadingRepository fuelReadingRepository;
    @Autowired private DayCloseRepository dayCloseRepository;
    @Autowired private DipCheckRepository dipCheckRepository;
    @Autowired private TankerDeliveryRepository deliveryRepository;

    @Test
    void creditNoteAfterTheDaysThatUsedTheFuelClosedLowersTheRestOfTheLotAndPostsTheUsedLitresOnItsOwnDate()
            throws Exception {
        PumpSetup setup = createPumpWithStock("0");
        long deliveryId = deliver(setup, "12000", "0", "11800", TODAY, null).get("id").asLong();
        long shiftId = openShift(setup);
        closeShift(setup, shiftId, "2000.000", "100000.00");
        moveShiftToYesterdayAndCloseThatDay(setup, shiftId);
        long claimId = claimRepository.findByTankerDeliveryId(deliveryId).orElseThrow().getId();

        perform(patch("/api/inventory/{pumpId}/shortage-claims/{claimId}/settle", setup.pumpId(), claimId), setup.owner(),
                Map.of("creditNoteAmount", new BigDecimal("18000"), "creditNoteReference", "CN-1",
                        "creditNoteDate", TODAY.toString()))
                .andExpect(status().isOk());

        assertThat(lotRepository.findByTankerDeliveryId(deliveryId).orElseThrow().getCostPricePerUnit())
                .isEqualByComparingTo("90.000");
        assertThat(lotConsumptionRepository.findByShiftId(shiftId))
                .allSatisfy(consumption -> assertThat(consumption.getCostPricePerUnit()).isEqualByComparingTo("91.525"));
        assertThat(costAdjustmentRepository.findByShortageClaimId(claimId)).hasValueSatisfying(adjustment -> {
            assertThat(adjustment.getAdjustmentDate()).isEqualTo(TODAY);
            assertThat(adjustment.getLitres()).isEqualByComparingTo("1000");
            assertThat(adjustment.getAmount()).isEqualByComparingTo("-1525.00");
        });
    }

    @Test
    void deliveryUnloadedAfterTheDaysLastDipCountsInTheNextPeriod() throws Exception {
        PumpSetup setup = createPumpWithStock("0");
        saveDip(setup, YESTERDAY.atTime(20, 0).atZone(TestDates.BUSINESS_ZONE).toOffsetDateTime(), "0");
        deliver(setup, "5000", "0", "5000", YESTERDAY,
                YESTERDAY.atTime(22, 0).atZone(TestDates.BUSINESS_ZONE).toOffsetDateTime());
        saveDip(setup, YESTERDAY.minusDays(1).atTime(20, 0).atZone(TestDates.BUSINESS_ZONE).toOffsetDateTime(), "0");
        saveDip(setup, TODAY.atStartOfDay(TestDates.BUSINESS_ZONE).toOffsetDateTime().plusMinutes(1), "5000");

        JsonNode periods = json(perform(get("/api/inventory/{pumpId}/reconciliation", setup.pumpId())
                .param("from", YESTERDAY.toString()).param("to", TODAY.toString()), setup.manager())
                .andExpect(status().isOk())).get("tanks").get(0).get("periods");

        assertThat(periods.get(0).get("deliveredLitres").decimalValue()).isEqualByComparingTo("0");
        assertThat(periods.get(1).get("deliveredLitres").decimalValue()).isEqualByComparingTo("5000");
        assertThat(periods.get(1).get("varianceLitres").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    void deliveryEnteredTodayIsUnloadedNowUnlessAnotherTimeIsGiven() throws Exception {
        PumpSetup setup = createPumpWithStock("0");
        OffsetDateTime before = TestDates.now().minusSeconds(1);

        JsonNode line = deliver(setup, "1000", "0", "1000", TODAY, null);

        assertThat(OffsetDateTime.parse(line.get("unloadedAt").asText())).isAfter(before);
    }

    @Test
    void dipCheckClearsEarlierShortfallsSoALaterDeliveryIsNotDrawnDownForThem() throws Exception {
        PumpSetup setup = createPumpWithStock("100");
        long shiftId = openShift(setup);
        closeShift(setup, shiftId, "1150.000", "15000.00");
        assertThat(fuelReadingRepository.findByShiftId(shiftId)).singleElement()
                .satisfies(reading -> assertThat(reading.getStockShortfallLitres()).isEqualByComparingTo("50"));

        perform(post("/api/inventory/{pumpId}/dip-checks", setup.pumpId()), setup.manager(),
                Map.of("tankId", setup.tank().getId(), "measuredQuantity", new BigDecimal("400"), "nozzleReadings", List.of()))
                .andExpect(status().is2xxSuccessful());
        deliver(setup, "1000", "400", "1400", TODAY, null);

        assertThat(fuelReadingRepository.findByShiftId(shiftId)).singleElement()
                .satisfies(reading -> assertThat(reading.getStockShortfallLitres()).isEqualByComparingTo("0"));
        assertThat(tankRepository.findById(setup.tank().getId()).orElseThrow().getCurrentStock())
                .isEqualByComparingTo("1400");
    }

    @Test
    void deliveryWhoseDipAfterFitsTheTankIsAcceptedEvenWhenBookStockSaysItWouldOverflow() throws Exception {
        PumpSetup setup = createPumpWithStock("1500");

        JsonNode line = deliver(setup, "19000", "900", "19900", TODAY, null);

        assertThat(line.get("receiptCheck").get("receivedLitres").decimalValue()).isEqualByComparingTo("19000");
    }

    @Test
    void billTotalCanBeCorrectedAndADifferenceFromTheLinesIsOnlyAWarning() throws Exception {
        PumpSetup setup = createPumpWithStock("0");
        JsonNode line = deliver(setup, "1000", "0", "1000", TODAY, null);

        JsonNode corrected = json(perform(patch("/api/inventory/{pumpId}/deliveries/{id}", setup.pumpId(), line.get("id").asLong()),
                setup.owner(), Map.of("quantityDelivered", new BigDecimal("1000"), "deliveryDate", TODAY.toString(),
                        "invoiceReference", line.get("invoiceReference").asText(), "billTotal", new BigDecimal("90500.00")))
                .andExpect(status().isOk()));

        assertThat(corrected.get("billTotal").decimalValue()).isEqualByComparingTo("90500.00");
        assertThat(corrected.get("billTotalDiffersFromLines").asBoolean()).isTrue();
        assertThat(deliveryRepository.findById(line.get("id").asLong()).orElseThrow().getBillTotal())
                .isEqualByComparingTo("90500.00");
    }

    private JsonNode deliver(PumpSetup setup, String invoiceLitres, String dipBefore, String dipAfter, LocalDate date,
                             OffsetDateTime unloadedAt) throws Exception {
        Map<String, Object> item = Map.of("tankId", setup.tank().getId(), "quantityDelivered", new BigDecimal(invoiceLitres),
                "costPricePerUnit", new BigDecimal("90"),
                "receiptCheck", receiptCheck(setup.pumpId(), setup.tank().getId(), dipBefore, dipAfter));
        Map<String, Object> batch = new HashMap<>();
        batch.put("deliveryDate", date.toString());
        batch.put("invoiceReference", "INV-" + shortId());
        batch.put("items", List.of(item));
        if (unloadedAt != null) {
            batch.put("unloadedAt", unloadedAt.toString());
        }
        ResultActions result = perform(post("/api/inventory/{pumpId}/deliveries/batch", setup.pumpId()), setup.owner(), batch);
        return json(result.andExpect(status().isCreated())).get(0);
    }

    private long openShift(PumpSetup setup) throws Exception {
        return json(perform(post("/api/pumps/{pumpId}/shifts/open", setup.pumpId()), setup.manager(),
                Map.of("duId", setup.du().getId(), "nozzleIds", List.of(setup.nozzle().getId()),
                        "operatorId", setup.operator().getId()))
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
    }

    private void closeShift(PumpSetup setup, long shiftId, String endReading, String cash) throws Exception {
        Map<String, Object> close = new HashMap<>();
        close.put("fuelReadings", List.of(Map.of("nozzleId", setup.nozzle().getId(), "endReading", new BigDecimal(endReading))));
        close.put("cashCollected", new BigDecimal(cash));
        close.put("upiCollected", BigDecimal.ZERO);
        close.put("cardCollected", BigDecimal.ZERO);
        close.put("fleetCardCollected", BigDecimal.ZERO);
        close.put("creditTotal", BigDecimal.ZERO);
        perform(post("/api/pumps/{pumpId}/shifts/{id}/close", setup.pumpId(), shiftId), setup.manager(), close)
                .andExpect(status().is2xxSuccessful());
    }

    private void moveShiftToYesterdayAndCloseThatDay(PumpSetup setup, long shiftId) {
        Shift shift = shiftRepository.findById(shiftId).orElseThrow();
        shift.setShiftDate(YESTERDAY);
        shiftRepository.save(shift);
        dayCloseRepository.save(DayClose.builder()
                .pumpId(setup.pumpId())
                .businessDate(YESTERDAY)
                .status(DayCloseStatus.CLOSED)
                .currentVersion(1)
                .closedByUserId(setup.manager().getId())
                .closedAt(TestDates.now())
                .build());
    }

    private void saveDip(PumpSetup setup, OffsetDateTime checkedAt, String litres) {
        dipCheckRepository.save(DipCheck.builder()
                .pumpId(setup.pumpId())
                .tankId(setup.tank().getId())
                .measuredQuantity(new BigDecimal(litres))
                .systemStock(new BigDecimal(litres))
                .checkedAt(checkedAt)
                .loggedByUserId(setup.manager().getId())
                .status(DipCheckStatus.WITHIN_TOLERANCE)
                .build());
    }
}
