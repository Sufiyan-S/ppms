package com.ppms.cash;

import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.TestDates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A correction that takes cash back out of the safe cannot take more than the safe still holds. */
class SafeOutflowIntegrationTest extends ApiIntegrationTest {

    private static final LocalDate TODAY = TestDates.today();

    @Autowired private CashEventRepository cashEventRepository;

    private PumpSetup setup;
    private long shiftId;

    /** A shift that sold 10 L at ₹100 and put ₹500 cash in the safe; ₹450 of it then went to the bank. */
    @BeforeEach
    void closeAShiftAndDepositMostOfItsCash() throws Exception {
        setup = createPumpWithStock("5000");
        shiftId = json(perform(post("/api/pumps/{pumpId}/shifts/open", setup.pumpId()), setup.manager(),
                Map.of("duId", setup.du().getId(), "nozzleIds", List.of(setup.nozzle().getId()),
                        "operatorId", setup.operator().getId()))
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
        Map<String, Object> closing = new HashMap<>();
        closing.put("fuelReadings", List.of(Map.of("nozzleId", setup.nozzle().getId(), "endReading", new BigDecimal("1010.000"))));
        closing.put("cashCollected", new BigDecimal("500.00"));
        closing.put("upiCollected", new BigDecimal("500.00"));
        closing.put("cardCollected", BigDecimal.ZERO);
        closing.put("fleetCardCollected", BigDecimal.ZERO);
        closing.put("creditTotal", BigDecimal.ZERO);
        closing.put("creditEntries", List.of());
        perform(post("/api/pumps/{pumpId}/shifts/{id}/close", setup.pumpId(), shiftId), setup.manager(), closing)
                .andExpect(status().isOk());
        perform(post("/api/pumps/{pumpId}/safe/deposits", setup.pumpId()), setup.owner(),
                Map.of("amount", new BigDecimal("450.00"), "bankAccount", "SBI current", "depositDate", TODAY.toString(),
                        "slipReference", "SLIP-" + shortId()))
                .andExpect(status().isCreated());
    }

    @Test
    void amendmentLoweringTheBagCashBelowWhatTheSafeStillHoldsIsRefused() throws Exception {
        perform(post("/api/pumps/{pumpId}/shifts/{id}/amend", setup.pumpId(), shiftId), setup.owner(),
                Map.of("fuelReadings", List.of(Map.of("nozzleId", setup.nozzle().getId(), "endReading", new BigDecimal("1010.000"))),
                        "cashCollected", new BigDecimal("400.00"), "upiCollected", new BigDecimal("500.00"),
                        "cardCollected", BigDecimal.ZERO, "fleetCardCollected", BigDecimal.ZERO, "reason", "Bag recounted"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CASH_OUT_EXCEEDS_BALANCE"))
                .andExpect(jsonPath("$.params.balance").value("50.00"));

        assertThat(cashEventRepository.computeBalance(setup.pumpId())).isEqualByComparingTo("50.00");
    }
}
