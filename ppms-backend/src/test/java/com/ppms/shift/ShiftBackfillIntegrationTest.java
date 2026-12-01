package com.ppms.shift;

import com.fasterxml.jackson.databind.JsonNode;
import com.ppms.cash.CashEvent;
import com.ppms.cash.CashEventRepository;
import com.ppms.cash.CashEventType;
import com.ppms.credit.CreditClient;
import com.ppms.credit.CreditClientRepository;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.TestDates;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import com.ppms.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The pump holds 1,000 L delivered yesterday; a backfilled shift sells petrol at ₹95/L. */
class ShiftBackfillIntegrationTest extends ApiIntegrationTest {

    private static final LocalDate YESTERDAY = TestDates.today().minusDays(1);

    @Autowired private CashEventRepository cashEventRepository;
    @Autowired private CreditClientRepository creditClientRepository;
    @Autowired private ShiftFuelReadingRepository fuelReadingRepository;

    private PumpSetup setup;

    @BeforeEach
    void createPump() throws Exception {
        setup = createPumpWithStock("1000");
    }

    @Test
    void backfillWhoseMeterRangeOverlapsAnotherShiftOnTheNozzleIsRefused() throws Exception {
        long liveShiftId = openShift();
        closeShift(liveShiftId, "1050.000", "5000.00");

        backfill(request("1020.000", "1030.000", "950.00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BACKFILL_READINGS_OVERLAP_SHIFT"));
    }

    @Test
    void backfillBelowEveryOtherShiftsRangeIsAccepted() throws Exception {
        long liveShiftId = openShift();
        closeShift(liveShiftId, "1050.000", "5000.00");
        Map<String, Object> request = request("990.000", "1000.000", "950.00");

        backfill(request).andExpect(status().isCreated());
    }

    @Test
    void creditTotalThatDiffersFromTheCreditEntriesIsRefused() throws Exception {
        CreditClient client = saveClient("100000.00");
        Map<String, Object> request = request("1000.000", "1010.000", "850.00");
        request.put("creditTotal", new BigDecimal("100.00"));
        request.put("creditEntries", List.of(Map.of("clientName", client.getName(), "clientId", client.getId(),
                "amount", new BigDecimal("50.00"), "fuelType", "PETROL")));

        backfill(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CREDIT_ENTRIES_TOTAL_MISMATCH"));
    }

    @Test
    void historicalCreditSaleIsNotHeldToTodaysCreditLimit() throws Exception {
        CreditClient client = saveClient("10.00");
        Map<String, Object> request = request("1000.000", "1010.000", "850.00");
        request.put("creditTotal", new BigDecimal("100.00"));
        request.put("creditEntries", List.of(Map.of("clientName", client.getName(), "clientId", client.getId(),
                "amount", new BigDecimal("100.00"), "fuelType", "PETROL")));

        backfill(request).andExpect(status().isCreated());
    }

    @Test
    void differenceWithinTheRoundingToleranceClosesBalancedAsRounding() throws Exception {
        JsonNode shift = json(backfill(request("1000.000", "1010.000", "949.50")).andExpect(status().isCreated()));

        assertThat(shift.get("status").asText()).isEqualTo("CLOSED_BALANCED");
        assertThat(shift.get("roundingAdjustment").decimalValue()).isEqualByComparingTo("-0.50");
    }

    @Test
    void shortageAboveTheEscalationThresholdNeedsOwnerApproval() throws Exception {
        Map<String, Object> request = request("1000.000", "1010.000", "300.00");
        request.put("discrepancyReason", "Cash went missing");

        JsonNode shift = json(backfill(request).andExpect(status().isCreated()));

        assertThat(shift.get("status").asText()).isEqualTo("CLOSED_DISCREPANCY_PENDING_APPROVAL");
    }

    @Test
    void bagCashOfABackfilledShiftEntersTheSafeOnTheShiftDate() throws Exception {
        long shiftId = json(backfill(request("1000.000", "1010.000", "950.00")).andExpect(status().isCreated()))
                .get("id").asLong();

        assertThat(cashInOf(shiftId)).singleElement().satisfies(event -> {
            assertThat(event.getAmount()).isEqualByComparingTo("950.00");
            assertThat(event.getEventDate()).isEqualTo(YESTERDAY);
        });
    }

    @Test
    void shiftBeforeTheSafesOpeningBalanceAddsNoCashBecauseTheCountedFloatAlreadyHoldsIt() throws Exception {
        perform(post("/api/pumps/{pumpId}/cash-events", setup.pumpId()), setup.owner(),
                Map.of("eventType", "OPENING_BALANCE", "amount", new BigDecimal("2000.00"), "description", "Safe",
                        "eventDate", TestDates.today().toString())).andExpect(status().isCreated());

        long shiftId = json(backfill(request("1000.000", "1010.000", "950.00")).andExpect(status().isCreated()))
                .get("id").asLong();

        assertThat(cashInOf(shiftId)).isEmpty();
    }

    @Test
    void backfillBeforeTheTanksLastDipCheckIsRefused() throws Exception {
        perform(post("/api/inventory/{pumpId}/dip-checks", setup.pumpId()), setup.manager(),
                Map.of("tankId", setup.tank().getId(), "measuredQuantity", new BigDecimal("1000"),
                        "nozzleReadings", List.of()))
                .andExpect(status().is2xxSuccessful());

        backfill(request("1000.000", "1010.000", "950.00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BACKFILL_BEFORE_LAST_DIP_CHECK"));
    }

    @Test
    void operatorWhoHasSinceLeftCanStillBeNamedOnAHistoricalShift() throws Exception {
        User leaver = saveUser(UserRole.OPERATOR, setup.pumpId());
        leaver.setStatus(UserStatus.INACTIVE);
        userRepository.save(leaver);
        Map<String, Object> request = request("1000.000", "1010.000", "950.00");
        request.put("operatorId", leaver.getId());

        backfill(request).andExpect(status().isCreated());
    }

    @Test
    void closingReadingAboveTheMetersMaximumIsRefused() throws Exception {
        backfill(request("1000.000", "100000000.000", "950.00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("END_READING_ABOVE_METER_MAX"));
    }

    @Test
    void neighbouringReadingsShowTheShiftsJustBeforeAndAfterTheBackfill() throws Exception {
        long liveShiftId = openShift();
        closeShift(liveShiftId, "1050.000", "5000.00");

        JsonNode neighbours = json(perform(get("/api/pumps/{pumpId}/shifts/backfill/neighbour-readings", setup.pumpId())
                .param("nozzleId", setup.nozzle().getId().toString())
                .param("shiftDate", YESTERDAY.toString())
                .param("shiftDefinitionId", setup.allDayShift().getId().toString()), setup.owner())
                .andExpect(status().isOk()));

        assertThat(neighbours.get("previousClosingReading").isNull()).isTrue();
        assertThat(neighbours.get("nextOpeningReading").decimalValue()).isEqualByComparingTo("1000.000");
        assertThat(neighbours.get("nextShiftDate").asText()).isEqualTo(TestDates.today().toString());
    }

    @Test
    void amendingABackfilledShiftDrawsOnlyStockThatWasThereOnItsDate() throws Exception {
        long shiftId = json(backfill(request("1000.000", "1010.000", "950.00")).andExpect(status().isCreated()))
                .get("id").asLong();
        recordDelivery(setup, "5000", "91.00", TestDates.today());

        perform(post("/api/pumps/{pumpId}/shifts/{id}/amend", setup.pumpId(), shiftId), setup.owner(),
                Map.of("fuelReadings", List.of(Map.of("nozzleId", setup.nozzle().getId(),
                                "endReading", new BigDecimal("2500.000"))),
                        "cashCollected", new BigDecimal("142500.00"), "upiCollected", BigDecimal.ZERO,
                        "cardCollected", BigDecimal.ZERO, "fleetCardCollected", BigDecimal.ZERO,
                        "reason", "Wrong closing reading"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BACKFILL_INSUFFICIENT_STOCK"));
        assertThat(fuelReadingRepository.findByShiftId(shiftId)).singleElement()
                .satisfies(reading -> assertThat(reading.getEndReading()).isEqualByComparingTo("1010.000"));
    }

    private org.springframework.test.web.servlet.ResultActions backfill(Map<String, Object> request) throws Exception {
        return perform(post("/api/pumps/{pumpId}/shifts/backfill", setup.pumpId()), setup.owner(), request);
    }

    private Map<String, Object> request(String opening, String closing, String cash) {
        Map<String, Object> request = new HashMap<>();
        request.put("shiftDefinitionId", setup.allDayShift().getId());
        request.put("shiftDate", YESTERDAY.toString());
        request.put("duId", setup.du().getId());
        request.put("operatorId", setup.operator().getId());
        request.put("nozzleReadings", List.of(Map.of("nozzleId", setup.nozzle().getId(),
                "openingReading", new BigDecimal(opening), "closingReading", new BigDecimal(closing))));
        request.put("cashCollected", new BigDecimal(cash));
        request.put("upiCollected", BigDecimal.ZERO);
        request.put("cardCollected", BigDecimal.ZERO);
        request.put("fleetCardCollected", BigDecimal.ZERO);
        request.put("creditTotal", BigDecimal.ZERO);
        request.put("fuelRateOverrides", Map.of("PETROL", new BigDecimal("95.00")));
        return request;
    }

    private CreditClient saveClient(String limit) {
        return creditClientRepository.save(CreditClient.builder()
                .pumpId(setup.pumpId())
                .name("Client " + shortId())
                .creditLimit(new BigDecimal(limit))
                .build());
    }

    private List<CashEvent> cashInOf(long shiftId) {
        return cashEventRepository.findAll().stream()
                .filter(event -> event.getEventType() == CashEventType.CASH_IN && Long.valueOf(shiftId).equals(event.getShiftId()))
                .toList();
    }

    private long openShift() throws Exception {
        return json(perform(post("/api/pumps/{pumpId}/shifts/open", setup.pumpId()), setup.manager(),
                Map.of("duId", setup.du().getId(), "nozzleIds", List.of(setup.nozzle().getId()),
                        "operatorId", setup.operator().getId()))
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
    }

    private void closeShift(long shiftId, String endReading, String cash) throws Exception {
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
}
