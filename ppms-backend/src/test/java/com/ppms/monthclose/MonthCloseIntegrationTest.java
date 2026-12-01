package com.ppms.monthclose;

import com.fasterxml.jackson.databind.JsonNode;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.TestDates;
import com.ppms.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Last month closes only once every day of it is approved or listed as an exception; its summary is stored as a
 * version, its days refuse changes and re-opens until the owner re-opens it, and a later close adds the next version.
 */
class MonthCloseIntegrationTest extends ApiIntegrationTest {

    private static final YearMonth LAST_MONTH = YearMonth.from(TestDates.today()).minusMonths(1);
    private static final LocalDate UNCLOSED_DAY = LAST_MONTH.atDay(10);
    private static final LocalDate UNAPPROVED_DAY = LAST_MONTH.atDay(11);

    @Autowired private JdbcTemplate jdbcTemplate;

    private PumpSetup setup;

    @BeforeEach
    void createPumpSetUpBeforeLastMonthWithItsMoneyMoved() throws Exception {
        setup = createPumpWithStock("0");
        jdbcTemplate.update("UPDATE pump_locations SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf(LAST_MONTH.minusMonths(1).atDay(1).atStartOfDay()), setup.pumpId());
        perform(post("/api/pumps/{pumpId}/cash-events", setup.pumpId()), setup.owner(),
                Map.of("eventType", "OPENING_BALANCE", "amount", new BigDecimal("1000.00"), "description", "Safe",
                        "eventDate", LAST_MONTH.atDay(2).toString())).andExpect(status().isCreated());
        perform(post("/api/pumps/{pumpId}/petty-cash/top-ups", setup.pumpId()), setup.manager(),
                Map.of("amount", new BigDecimal("200.00"), "entryDate", LAST_MONTH.atDay(5).toString()))
                .andExpect(status().isCreated());
        perform(post("/api/pumps/{pumpId}/expenses", setup.pumpId()), setup.owner(),
                Map.of("category", "UTILITIES", "amount", new BigDecimal("300.00"), "description", "Electricity",
                        "expenseDate", LAST_MONTH.atDay(3).toString(), "paidFrom", "BANK")).andExpect(status().isCreated());
        for (LocalDate day : LAST_MONTH.atDay(1).datesUntil(LAST_MONTH.atEndOfMonth().plusDays(1)).toList()) {
            if (!day.equals(UNCLOSED_DAY)) {
                jdbcTemplate.update("""
                        INSERT INTO day_closes (pump_id, business_date, status, current_version, closed_by_user_id,
                                                closed_at, approved_by_user_id, approved_at)
                        VALUES (?, ?, ?, 1, ?, NOW(), ?, ?)
                        """, setup.pumpId(), day, day.equals(UNAPPROVED_DAY) ? "CLOSED" : "APPROVED", setup.owner().getId(),
                        day.equals(UNAPPROVED_DAY) ? null : setup.owner().getId(),
                        day.equals(UNAPPROVED_DAY) ? null : java.sql.Timestamp.valueOf(day.atTime(23, 0)));
            }
        }
    }

    @Test
    void monthWithEveryDayApprovedOrExcusedClosesAndStoresItsSummary() throws Exception {
        JsonNode before = json(perform(get("/api/pumps/{pumpId}/month-closes/{month}", setup.pumpId(), LAST_MONTH),
                setup.admin()).andExpect(status().isOk()));
        assertThat(before.get("days")).hasSize(LAST_MONTH.lengthOfMonth());
        assertThat(before.get("notReadyDayCount").asInt()).isEqualTo(2);
        assertThat(before.get("status").isNull()).isTrue();


        JsonNode closed = json(close(setup.admin(), exceptions()).andExpect(status().isOk()));

        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.get("currentVersion").asInt()).isEqualTo(1);
        JsonNode summary = closed.get("summary");
        assertThat(summary.get("month").asText()).isEqualTo(LAST_MONTH.toString());
        assertThat(summary.get("businessDayCount").asInt()).isEqualTo(LAST_MONTH.lengthOfMonth());
        assertThat(summary.get("approvedDayCount").asInt()).isEqualTo(LAST_MONTH.lengthOfMonth() - 2);
        assertThat(summary.get("exceptions").findValuesAsText("statusCode")).containsExactly("NOT_CLOSED", "CLOSED");
        assertThat(summary.get("costs").get("expenses").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(summary.get("costs").get("total").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(summary.get("netProfit").decimalValue()).isEqualByComparingTo(
                summary.get("grossProfit").decimalValue().subtract(new BigDecimal("300.00")));
        assertThat(summary.get("safeClosing").decimalValue()).isEqualByComparingTo("800.00");
        assertThat(summary.get("pettyCashClosing").decimalValue()).isEqualByComparingTo("200.00");
        assertThat(summary.get("tanks")).hasSize(1);
        assertThat(summary.get("payments").get("total").decimalValue()).isEqualByComparingTo("0.00");
    }

    @Test
    void monthNetProfitIsTheProfitAndLossNetOfTheSameMonthWithCounterSalesIncluded() throws Exception {
        sellCounterProductOn(UNCLOSED_DAY);

        JsonNode summary = json(close(setup.owner(), exceptions()).andExpect(status().isOk())).get("summary");
        JsonNode report = json(perform(get("/api/pumps/{pumpId}/reports/profit-loss", setup.pumpId())
                .param("from", LAST_MONTH.atDay(1).toString()).param("to", LAST_MONTH.atEndOfMonth().toString()),
                setup.owner()).andExpect(status().isOk()));

        assertThat(report.get("productGrossProfit").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(summary.get("productMargin").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(summary.get("netProfit").decimalValue()).isEqualByComparingTo(report.get("netOperatingProfit").decimalValue());
    }

    @Test
    void creditCollectedInTheMonthKeepsAPaymentReversedTheNextMonthAsTheDayFiguresDo() throws Exception {
        Map<String, Object> client = new HashMap<>();
        client.put("name", "Client " + shortId());
        client.put("phone", "9" + String.format("%09d", Math.abs(System.nanoTime()) % 1_000_000_000L));
        long clientId = json(perform(post("/api/pumps/{pumpId}/credit-clients", setup.pumpId()), setup.manager(), client)
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
        long shiftId = json(perform(post("/api/pumps/{pumpId}/shifts/open", setup.pumpId()), setup.manager(),
                Map.of("duId", setup.du().getId(), "nozzleIds", List.of(setup.nozzle().getId()),
                        "operatorId", setup.operator().getId()))
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
        perform(post("/api/pumps/{pumpId}/shifts/{id}/credit-entries", setup.pumpId(), shiftId), setup.manager(),
                Map.of("clientName", "Client", "clientId", clientId, "amount", new BigDecimal("500.00"), "fuelType", "PETROL"))
                .andExpect(status().is2xxSuccessful());
        long paymentId = json(perform(post("/api/pumps/{pumpId}/credit-ledger/{clientId}/payments", setup.pumpId(), clientId),
                setup.owner(), Map.of("amount", new BigDecimal("500.00"), "paymentMode", "UPI",
                        "paidAt", UNCLOSED_DAY.toString(), "referenceNo", "UTR" + shortId()))
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
        perform(post("/api/pumps/{pumpId}/credit-ledger/payments/{paymentId}/reverse", setup.pumpId(), paymentId),
                setup.owner(), Map.of("reason", "Cheque bounced")).andExpect(status().is2xxSuccessful());

        JsonNode summary = json(close(setup.owner(), exceptions()).andExpect(status().isOk())).get("summary");

        assertThat(summary.get("credit").get("collected").decimalValue()).isEqualByComparingTo("500.00");
    }

    @Test
    void closedMonthRefusesDayReopensAndWritesOnItsDaysUntilTheOwnerReopensIt() throws Exception {
        close(setup.owner(), exceptions()).andExpect(status().isOk());

        perform(post("/api/pumps/{pumpId}/day-closes/{date}/reopen", setup.pumpId(), LAST_MONTH.atDay(1)), setup.owner(),
                Map.of("reason", "Fix a reading"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MONTH_CLOSED"))
                .andExpect(jsonPath("$.params.month").value(LAST_MONTH.toString()));
        perform(post("/api/pumps/{pumpId}/expenses", setup.pumpId()), setup.owner(),
                Map.of("category", "OTHER", "amount", new BigDecimal("50.00"), "description", "Late bill",
                        "expenseDate", UNCLOSED_DAY.toString(), "paidFrom", "BANK"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MONTH_CLOSED"));

        reopen(setup.admin()).andExpect(status().isForbidden());
        JsonNode reopened = json(reopen(setup.owner()).andExpect(status().isOk()));
        assertThat(reopened.get("status").asText()).isEqualTo("REOPENED");
        assertThat(reopened.get("versions").get(0).get("reopenReason").asText()).isEqualTo("Supplier bill arrived late");

        perform(post("/api/pumps/{pumpId}/expenses", setup.pumpId()), setup.owner(),
                Map.of("category", "OTHER", "amount", new BigDecimal("50.00"), "description", "Late bill",
                        "expenseDate", UNCLOSED_DAY.toString(), "paidFrom", "BANK"))
                .andExpect(status().isCreated());
    }

    @Test
    void managersAndOwnersOfOtherPumpsCannotSeeOrCloseMonthCloses() throws Exception {
        perform(get("/api/pumps/{pumpId}/month-closes/{month}", setup.pumpId(), LAST_MONTH), setup.manager())
                .andExpect(status().isForbidden());
        close(setup.manager(), exceptions()).andExpect(status().isForbidden());
        perform(get("/api/pumps/{pumpId}/month-closes", setup.pumpId()), createPumpWithStock("0").owner())
                .andExpect(status().isForbidden());
    }

    /** Two units at ₹450 that cost ₹300 each, sold on {@code day}: a ₹300 margin. */
    private void sellCounterProductOn(LocalDate day) throws Exception {
        long productId = json(perform(post("/api/pumps/{pumpId}/ancillary/products", setup.pumpId()), setup.owner(),
                Map.of("name", "Engine Oil " + shortId(), "brand", "Castrol", "packageSize", new BigDecimal("1"),
                        "unitOfMeasure", "LITRE", "lowStockThreshold", 2, "gstRatePercent", new BigDecimal("18")))
                .andExpect(status().is2xxSuccessful())).get("id").asLong();
        perform(post("/api/pumps/{pumpId}/ancillary/products/{id}/prices", setup.pumpId(), productId), setup.owner(),
                Map.of("pricePerUnit", new BigDecimal("450.00"))).andExpect(status().is2xxSuccessful());
        perform(post("/api/pumps/{pumpId}/ancillary/products/{id}/deliveries", setup.pumpId(), productId), setup.owner(),
                Map.of("quantityUnits", 10, "costPricePerUnit", new BigDecimal("300.00"),
                        "deliveryDate", TestDates.today().toString(), "invoiceReference", "AN-" + shortId()))
                .andExpect(status().is2xxSuccessful());
        jdbcTemplate.update("UPDATE ancillary_product_prices SET effective_from = effective_from - INTERVAL '70 days' WHERE product_id = ?",
                productId);
        jdbcTemplate.update("UPDATE ancillary_stock_lots SET delivery_date = delivery_date - 70 WHERE product_id = ?", productId);
        Map<String, Object> sale = new HashMap<>();
        sale.put("productId", productId);
        sale.put("saleDate", day.toString());
        sale.put("quantityUnits", 2);
        sale.put("paymentMode", "CASH");
        perform(post("/api/pumps/{pumpId}/ancillary/sales/backfill", setup.pumpId()), setup.owner(), sale)
                .andExpect(status().is2xxSuccessful());
    }

    private static List<Map<String, Object>> exceptions() {
        return List.of(
                Map.of("date", UNCLOSED_DAY.toString(), "reason", "Pump shut for repairs"),
                Map.of("date", UNAPPROVED_DAY.toString(), "reason", "Owner travelling, approves later"));
    }

    private ResultActions close(User user, List<Map<String, Object>> exceptions) throws Exception {
        return perform(post("/api/pumps/{pumpId}/month-closes/{month}/close", setup.pumpId(), LAST_MONTH), user,
                Map.of("exceptions", exceptions));
    }

    private ResultActions reopen(User user) throws Exception {
        return perform(post("/api/pumps/{pumpId}/month-closes/{month}/reopen", setup.pumpId(), LAST_MONTH), user,
                Map.of("reason", "Supplier bill arrived late"));
    }
}
