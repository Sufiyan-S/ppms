package com.ppms.common;

import com.ppms.support.TestDates;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Each read endpoint: the permitted role gets 200, a role outside its rule gets 403, another pump's owner gets 403.
 * Each write endpoint listed: a role outside its rule and another pump's owner get 403.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EndpointAccessMatrixIntegrationTest extends ApiIntegrationTest {

    private static final String TODAY = TestDates.today().toString();
    private static final String RANGE = "?from=" + TODAY + "&to=" + TODAY;
    private static final Map<String, Object> APPROVAL_DECISION = Map.of("action", "APPROVED",
            "items", List.of(Map.of("kind", "EXPENSE", "id", 1)));

    private PumpSetup setup;
    private PumpSetup otherPump;

    @BeforeAll
    void createTwoPumps() throws Exception {
        setup = createPumpWithStock("1000");
        otherPump = createPumpWithStock("0");
    }

    static Stream<Arguments> readEndpoints() {
        return Stream.of(
                Arguments.of("/api/pumps/{pumpId}/credit-ledger", "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/credit-clients", "MANAGER", null),
                Arguments.of("/api/pumps/{pumpId}/credit-clients/credit-standing", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/credit-ledger/payments/pending", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/credit-invoices", "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/credit-invoices/credit-notes", "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/fuel-prices/current", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/fuel-prices/for-date?date=" + TODAY, "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/expenses", "ACCOUNTANT", null),
                Arguments.of("/api/pumps/{pumpId}/settlements/wallet", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/settlement-configs", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/notifications", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/notifications/history", "ACCOUNTANT", null),
                Arguments.of("/api/pumps/{pumpId}/settlements/pending-by-age", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/settlements/charges?paymentType=CARD&amount=100&amountBasis=NET", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/setup-checklist", "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/audit-logs/actors", "OWNER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/handovers", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/cash-events", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/shift-plans/planned-operators?shiftDefinitionId={definitionId}&date=" + TODAY, "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/documents", "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/audit-logs", "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/leakage-radar", "OWNER", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/leakage-radar?days=90", "ADMIN", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/supplier-payments", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/suppliers", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/supplier-ledger", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/reports/gst-summary?month=" + TODAY.toString().substring(0, 7), "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/tankers", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/calibrations", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/closures", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/balance-sheets", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/reports/profit-loss" + RANGE, "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/reports/dip-pl" + RANGE, "OWNER", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/reports/inventory-lots/all", "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/reports/operator-discrepancy" + RANGE, "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/reports/interest-accrual" + RANGE, "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/payroll", "OWNER", "ADMIN"),
                Arguments.of("/api/pumps/{pumpId}/payroll/payable-staff" + RANGE, "OWNER", "ADMIN"),
                Arguments.of("/api/pumps/{pumpId}/payroll/payable-staff" + RANGE, "OWNER", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/staff-advances", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/staff-advances", "ADMIN", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/bank-reconciliation/imports", "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/export/shifts" + RANGE, "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/ancillary/products", "OPERATOR", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/shifts/active", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/shifts/history", "MANAGER", null),
                Arguments.of("/api/pumps/{pumpId}/shifts/history", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/fuel-transactions", "ACCOUNTANT", null),
                Arguments.of("/api/pumps/{pumpId}/fuel-transactions", "OPERATOR", null),
                Arguments.of("/api/pumps/{pumpId}/dus", "MANAGER", null),
                Arguments.of("/api/pumps/{pumpId}/shift-definitions", "MANAGER", null),
                Arguments.of("/api/inventory/{pumpId}/tanks", "MANAGER", "OPERATOR"),
                Arguments.of("/api/inventory/{pumpId}/deliveries", "MANAGER", "OPERATOR"),
                Arguments.of("/api/inventory/{pumpId}/dip-checks", "MANAGER", "OPERATOR"),
                Arguments.of("/api/inventory/{pumpId}/reconciliation" + RANGE, "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/inventory/{pumpId}/receipt-nozzles", "MANAGER", "OPERATOR"),
                Arguments.of("/api/inventory/{pumpId}/shortage-claims", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/safe", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/safe/ledger", "OWNER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/safe/counts", "ADMIN", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/safe/deposits", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/cash-drops/pending", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/day-closes", "MANAGER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/day-closes", "OWNER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/day-closes/preview?date=" + TODAY, "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/collections/dashboard", "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/collections/reminders/due", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/collections/statements", "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/collection-settings", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/credit-limit-settings", "MANAGER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/setup-checklist", "OWNER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/leakage-radar", "OWNER", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/credit-ledger/aging", "ACCOUNTANT", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/attention", "OWNER", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/attention", "OWNER", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/approvals", "ADMIN", "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/approvals", "ADMIN", "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/approvals", "ADMIN", "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/audit-logs", "OWNER", null));
    }

    @ParameterizedTest(name = "{0} allows {1}")
    @MethodSource("readEndpoints")
    void permittedRoleCanReadTheEndpoint(String path, String allowedRole, String deniedRole) throws Exception {
        perform(request(path, setup), staff(allowedRole)).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "{0} refuses {2}")
    @MethodSource("readEndpoints")
    void roleOutsideTheRuleIsRefused(String path, String allowedRole, String deniedRole) throws Exception {
        if (deniedRole == null) {
            return;
        }
        perform(request(path, setup), staff(deniedRole)).andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "{0} refuses another pump's owner")
    @MethodSource("readEndpoints")
    void ownerOfAnotherPumpIsRefused(String path, String allowedRole, String deniedRole) throws Exception {
        perform(request(path, setup), otherPump.owner()).andExpect(status().isForbidden());
    }

    static Stream<Arguments> writeEndpoints() {
        return Stream.of(
                Arguments.of("/api/pumps/{pumpId}/credit-clients/1/extensions/1/revoke", Map.of("reason", "Matrix"), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/bank-reconciliation/lines/1", Map.of("status", "IGNORED"), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/bank-reconciliation/lines/1/accept-suggestion", Map.of(), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/bank-reconciliation/imports/1/auto-match", Map.of(), "ACCOUNTANT"),
                Arguments.of("/api/inventory/{pumpId}/shortage-claims/1/settle", Map.of("creditNoteAmount", 1,
                        "creditNoteReference", "CN", "creditNoteDate", TODAY), "MANAGER"),
                Arguments.of("/api/inventory/{pumpId}/shortage-claims/1/reject", Map.of("reason", "Matrix"), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/cash-drops/1/confirm", Map.of(), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/cash-drops/1/reject", Map.of("reason", "Matrix"), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/safe/counts", Map.of("countedAmount", 1), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/safe/deposits", Map.of("amount", 1, "bankAccount", "SBI",
                        "depositDate", TODAY, "slipReference", "M-1"), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/day-closes/" + TODAY + "/close", Map.of(), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/day-closes/" + TODAY + "/close", Map.of(), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/day-closes/" + TODAY + "/approve", Map.of(), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/day-closes/" + TODAY + "/reopen", Map.of("reason", "Matrix"), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/day-closes/" + TODAY + "/comments", Map.of("message", "Matrix"), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/collections/clients/1/reminders", Map.of("method", "CALL"), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/collections/clients/1/promises", Map.of("amount", 1,
                        "promisedDate", TODAY), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/collections/promises/1", Map.of("amount", 1,
                        "promisedDate", TODAY), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/collections/promises/1/cancel", Map.of("reason", "Matrix"), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/collections/promises/1/cancel", Map.of("reason", "Matrix"), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/payroll/1/status", Map.of("status", "PAID", "paidDate", TODAY,
                        "paymentMode", "CASH"), "ADMIN"),
                Arguments.of("/api/pumps/{pumpId}/staff-advances", Map.of("staffUserId", 1, "amount", 1,
                        "advanceDate", TODAY), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/staff-advances/1/void", Map.of("voidReason", "Matrix"), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/shifts/1/blind-count", Map.of("cashCollected", 1, "upiCollected", 0,
                        "cardCollected", 0, "fleetCardCollected", 0), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/shifts/1/operators", Map.of("operatorId", 1), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/shifts/1/nozzle-swaps", Map.of("nozzleId", 1, "toOperatorId", 1,
                        "meterReading", 1), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/shifts/1/reliefs", Map.of("relievedOperatorId", 1, "reliefOperatorId", 2,
                        "readings", List.of(Map.of("nozzleId", 1, "meterReading", 1))), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/shifts/1/reliefs/1/end", Map.of(
                        "readings", List.of(Map.of("nozzleId", 1, "meterReading", 1))), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/collection-settings", Map.of("reminderStageDays", List.of(7),
                        "backdatedPaymentApprovalDays", 7), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/credit-ledger/payments/1/reverse", Map.of("reason", "Matrix"), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/credit-ledger/payments/1/reverse", Map.of("reason", "Matrix"), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/imports/staff/preview", Map.of("rows", List.of()), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/imports/staff", Map.of("rows", List.of()), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/imports/credit-clients", Map.of("rows", List.of()), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/imports/products", Map.of("rows", List.of()), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/imports/tank-stock", Map.of("rows", List.of()), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/credit-limit-settings", Map.of("defaultCreditLimit", 0,
                        "managerLimitCap", 1000, "nearLimitPercent", 90), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/safe/deposits", Map.of("amount", 1, "bankAccount", "SBI",
                        "depositDate", TODAY, "slipReference", "M-1"), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/collections/clients/1/promises", Map.of("amount", 1,
                        "promisedDate", TODAY), "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/shifts/open", Map.of("duId", 1, "nozzleIds", List.of(1),
                        "operatorId", 1), "OPERATOR"),
                Arguments.of("/api/pumps/{pumpId}/shifts/backfill", backfillBody(), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/ancillary/products/1", Map.of("brand", "Shell"), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/ancillary/products/1/deliveries", Map.of("quantityUnits", 1,
                        "costPricePerUnit", 1, "deliveryDate", TODAY), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/fuel-prices", Map.of("fuelType", "PETROL", "pricePerUnit", 101,
                        "confirmed", true), "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/approvals/decisions", APPROVAL_DECISION, "MANAGER"),
                Arguments.of("/api/pumps/{pumpId}/approvals/decisions", APPROVAL_DECISION, "ACCOUNTANT"),
                Arguments.of("/api/pumps/{pumpId}/approvals/decisions", APPROVAL_DECISION, "OPERATOR"));
    }

    private static Map<String, Object> backfillBody() {
        Map<String, Object> body = new HashMap<>();
        body.put("shiftDefinitionId", 1);
        body.put("shiftDate", TestDates.today().minusDays(1).toString());
        body.put("duId", 1);
        body.put("operatorId", 1);
        body.put("nozzleReadings", List.of(Map.of("nozzleId", 1, "openingReading", 1000, "closingReading", 1010)));
        body.put("cashCollected", 1000);
        body.put("upiCollected", 0);
        body.put("cardCollected", 0);
        body.put("fleetCardCollected", 0);
        body.put("creditTotal", 0);
        return body;
    }

    @ParameterizedTest(name = "{0} refuses {2}")
    @MethodSource("writeEndpoints")
    void roleOutsideTheWriteRuleIsRefused(String path, Map<String, Object> body, String deniedRole) throws Exception {
        perform(write(path, setup), staff(deniedRole), body).andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "{0} refuses another pump's owner")
    @MethodSource("writeEndpoints")
    void ownerOfAnotherPumpCannotWrite(String path, Map<String, Object> body, String deniedRole) throws Exception {
        perform(write(path, setup), otherPump.owner(), body).andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder write(String path, PumpSetup pump) {
        String resolved = path.replace("{pumpId}", pump.pumpId().toString());
        if (path.endsWith("/collection-settings") || path.endsWith("/credit-limit-settings")
                || path.matches(".*/collections/promises/\\d+$")) {
            return put(resolved);
        }
        return path.endsWith("/revoke") || path.endsWith("/reverse") || path.contains("/safe/") || path.contains("/day-closes/")
                || path.contains("/collections/") || path.endsWith("/accept-suggestion") || path.endsWith("/auto-match")
                || path.contains("/imports/") || path.contains("/shifts/") || path.endsWith("/staff-advances")
                || path.endsWith("/approvals/decisions") || path.endsWith("/deliveries") || path.endsWith("/fuel-prices")
                ? post(resolved) : patch(resolved);
    }

    private MockHttpServletRequestBuilder request(String path, PumpSetup pump) {
        return get(path.replace("{pumpId}", pump.pumpId().toString())
                .replace("{definitionId}", pump.allDayShift().getId().toString()));
    }

    private User staff(String role) {
        return switch (role) {
            case "OWNER" -> setup.owner();
            case "ADMIN" -> setup.admin();
            case "MANAGER" -> setup.manager();
            case "OPERATOR" -> setup.operator();
            case "ACCOUNTANT" -> setup.accountant();
            default -> throw new IllegalArgumentException("Unknown role " + role);
        };
    }
}
