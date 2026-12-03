package com.ppms.adjustment;

import com.fasterxml.jackson.databind.JsonNode;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A meter reset or replacement comes with the old meter's final reading and a dip check of the nozzle's tank. It never
 * moves tank stock; the dip check sets it. A manager's adjustment waits for an Owner/Admin, who is notified.
 */
class MeterAdjustmentIntegrationTest extends ApiIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;

    private PumpSetup setup;

    @BeforeEach
    void createPump() throws Exception {
        setup = createPumpWithStock("5000");
        setReading("1000.000");
    }

    @Test
    void managersResetWaitsForApprovalNotifiesOnlyOwnersAndAdminsAndOnApprovalLeavesStockToTheDip() throws Exception {
        JsonNode requested = json(adjust(setup.manager(), reset("1012.500", "4987.5")).andExpect(status().isCreated()));

        assertThat(requested.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(requested.get("dispensedAfterLastClose").decimalValue()).isEqualByComparingTo("12.500");
        assertThat(lastReading()).isEqualByComparingTo("1000.000");
        assertThat(tankStock()).isEqualByComparingTo("4987.500");

        JsonNode queued = pendingApproval(requested.get("id").asLong());
        assertThat(queued.get("adjustmentType").asText()).isEqualTo("RESET");
        assertThat(queued.get("amount").isNull()).isTrue();
        assertThat(queued.get("litres").decimalValue()).isEqualByComparingTo("12.500");
        assertThat(queued.get("oldMeterFinalReading").decimalValue()).isEqualByComparingTo("1012.500");
        assertThat(queued.get("nozzleLabel").asText()).contains("Nozzle");
        assertThat(queued.get("dipCheck").get("measuredQuantity").decimalValue()).isEqualByComparingTo("4987.5");
        assertThat(queued.get("dipCheck").get("expectedStock").decimalValue()).isEqualByComparingTo("5000");
        assertThat(queued.get("dipCheck").get("variance").decimalValue()).isEqualByComparingTo("-12.5");
        assertThat(notificationTypes(setup.owner())).contains("METER_ADJUSTMENT_REQUESTED");
        assertThat(notificationTypes(setup.admin())).contains("METER_ADJUSTMENT_REQUESTED");
        assertThat(notificationTypes(setup.manager())).doesNotContain("METER_ADJUSTMENT_REQUESTED");
        assertThat(notificationTypes(setup.operator())).doesNotContain("METER_ADJUSTMENT_REQUESTED");
        assertThat(notificationTypes(setup.accountant())).doesNotContain("METER_ADJUSTMENT_REQUESTED");

        decide(requested.get("id").asLong(), "APPROVED", null).andExpect(jsonPath("$.succeeded").value(1));

        assertThat(lastReading()).isEqualByComparingTo("0");
        assertThat(tankStock()).isEqualByComparingTo("4987.500");
        assertThat(drainCount()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT reviewed_by_user_id FROM nozzle_reading_adjustments WHERE id = ?",
                Long.class, requested.get("id").asLong())).isEqualTo(setup.owner().getId());
        assertThat(auditActions()).contains("METER_ADJUSTMENT_REQUESTED", "METER_ADJUSTMENT_APPROVED");
    }

    @Test
    void ownersReplacementIsAppliedAtOnceWithTheNewStartAndMaximumAndNeverDrainsTheTank() throws Exception {
        Map<String, Object> body = reset("1000.000", "5000");
        body.put("adjustmentType", "METER_REPLACED");
        body.put("newMeterStartReading", new BigDecimal("500"));
        body.put("newMeterMaxValue", new BigDecimal("999999.999"));
        adjust(setup.owner(), body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.dispensedAfterLastClose").value(0.0));

        assertThat(lastReading()).isEqualByComparingTo("500.000");
        assertThat(jdbcTemplate.queryForObject("SELECT max_meter_value FROM nozzles WHERE id = ?", BigDecimal.class,
                setup.nozzle().getId())).isEqualByComparingTo("999999.999");
        assertThat(tankStock()).isEqualByComparingTo("5000.000");
        assertThat(drainCount()).isZero();
        assertThat(auditActions()).contains("METER_READING_ADJUSTED");
        assertThat(notificationTypes(setup.owner())).doesNotContain("METER_ADJUSTMENT_REQUESTED");
        JsonNode history = json(perform(get("/api/pumps/{pumpId}/nozzles/{nozzleId}/reading-adjustments", setup.pumpId(),
                setup.nozzle().getId()), setup.owner()).andExpect(status().isOk()));
        assertThat(history.get(0).get("adjustmentType").asText()).isEqualTo("METER_REPLACED");
        assertThat(history.get(0).get("dipCheck").get("measuredQuantity").decimalValue()).isEqualByComparingTo("5000");
    }

    @Test
    void customReadingAndAFinalReadingBelowTheLastReadingAreRefused() throws Exception {
        Map<String, Object> custom = reset("1000.000", "5000");
        custom.put("adjustmentType", "CUSTOM_READING");
        adjust(setup.owner(), custom).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ADJUSTMENT_TYPE_INVALID"));

        adjust(setup.owner(), reset("990.000", "5000")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("METER_ADJUSTMENT_FINAL_BELOW_LAST_READING"));
        assertThat(lastReading()).isEqualByComparingTo("1000.000");
    }

    @Test
    void secondRequestWaitsUntilTheFirstIsDecidedAndARejectedRequestLeavesTheMeter() throws Exception {
        long requested = json(adjust(setup.manager(), reset("1000.000", "5000")).andExpect(status().isCreated()))
                .get("id").asLong();
        adjust(setup.admin(), reset("1000.000", "5000")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("METER_ADJUSTMENT_ALREADY_PENDING"));

        decide(requested, "REJECTED", "Not convinced").andExpect(jsonPath("$.succeeded").value(1));
        assertThat(lastReading()).isEqualByComparingTo("1000.000");
    }

    @Test
    void operatorsAndAccountantsCannotAdjustTheMeter() throws Exception {
        for (User user : List.of(setup.operator(), setup.accountant())) {
            adjust(user, reset("1000.000", "5000")).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ADJUSTMENT_OWNER_OR_ADMIN_ONLY"));
        }
        assertThat(lastReading()).isEqualByComparingTo("1000.000");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM dip_checks WHERE pump_id = ?", Long.class,
                setup.pumpId())).isZero();
    }

    @Test
    void adjustmentWithoutADipCheckIsRefused() throws Exception {
        Map<String, Object> body = reset("1000.000", "5000");
        body.remove("dipCheck");
        adjust(setup.owner(), body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FIELD_REQUIRED"))
                .andExpect(jsonPath("$.params.fieldCode").value("DIP_CHECK"));
        assertThat(lastReading()).isEqualByComparingTo("1000.000");
    }

    @Test
    void dipVarianceBeyondTheTankToleranceNotifiesOwnersButNeverBlocksTheAdjustment() throws Exception {
        adjust(setup.owner(), reset("1000.000", "4900")).andExpect(status().isCreated());

        assertThat(lastReading()).isEqualByComparingTo("0");
        assertThat(tankStock()).isEqualByComparingTo("4900.000");
        assertThat(notificationTypes(setup.owner())).contains("DIP_CHECK_VARIANCE");
        assertThat(notificationTypes(setup.manager())).doesNotContain("DIP_CHECK_VARIANCE");
    }

    private ResultActions adjust(User user, Map<String, Object> body) throws Exception {
        return perform(adjustmentsOf(), user, body);
    }

    private Map<String, Object> reset(String oldMeterFinalReading, String measuredLitres) {
        Map<String, Object> dipCheck = new HashMap<>();
        dipCheck.put("tankId", setup.tank().getId());
        dipCheck.put("measuredQuantity", new BigDecimal(measuredLitres));
        Map<String, Object> body = new HashMap<>();
        body.put("adjustmentType", "RESET");
        body.put("oldMeterFinalReading", new BigDecimal(oldMeterFinalReading));
        body.put("reason", "Meter serviced");
        body.put("dipCheck", dipCheck);
        return body;
    }

    private MockHttpServletRequestBuilder adjustmentsOf() {
        return post("/api/pumps/{pumpId}/nozzles/{nozzleId}/reading-adjustments", setup.pumpId(), setup.nozzle().getId());
    }

    private ResultActions decide(long adjustmentId, String action, String reason) throws Exception {
        Map<String, Object> body = reason == null
                ? Map.of("items", List.of(Map.of("kind", "METER_ADJUSTMENT", "id", adjustmentId)), "action", action)
                : Map.of("items", List.of(Map.of("kind", "METER_ADJUSTMENT", "id", adjustmentId)), "action", action,
                        "reason", reason);
        return perform(post("/api/pumps/{pumpId}/approvals/decisions", setup.pumpId()), setup.owner(), body)
                .andExpect(status().isOk());
    }

    private JsonNode pendingApproval(long adjustmentId) throws Exception {
        for (JsonNode item : json(perform(get("/api/pumps/{pumpId}/approvals", setup.pumpId()), setup.owner())
                .andExpect(status().isOk()))) {
            if ("METER_ADJUSTMENT".equals(item.get("kind").asText()) && item.get("id").asLong() == adjustmentId) {
                return item;
            }
        }
        throw new AssertionError("Meter adjustment " + adjustmentId + " missing from the approval queue");
    }

    private List<String> notificationTypes(User user) throws Exception {
        return json(perform(get("/api/pumps/{pumpId}/notifications", setup.pumpId()), user)
                .andExpect(status().isOk())).findValuesAsText("type");
    }

    private void setReading(String reading) {
        jdbcTemplate.update("UPDATE nozzles SET last_reading = ?::numeric WHERE id = ?", reading, setup.nozzle().getId());
    }

    private BigDecimal lastReading() {
        return jdbcTemplate.queryForObject("SELECT last_reading FROM nozzles WHERE id = ?", BigDecimal.class,
                setup.nozzle().getId());
    }

    private BigDecimal tankStock() {
        return jdbcTemplate.queryForObject("SELECT current_stock FROM underground_tanks WHERE id = ?", BigDecimal.class,
                setup.nozzle().getTankId());
    }

    private long drainCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM fuel_dip_entries WHERE pump_id = ?", Long.class,
                setup.pumpId());
    }

    private List<String> auditActions() {
        return jdbcTemplate.queryForList("SELECT action::text FROM audit_logs WHERE pump_id = ?", String.class,
                setup.pumpId());
    }
}
