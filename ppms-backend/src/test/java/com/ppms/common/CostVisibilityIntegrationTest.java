package com.ppms.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Through the real security chain: a manager gets no purchase cost and cannot change the selling price. */
class CostVisibilityIntegrationTest extends ApiIntegrationTest {

    private PumpSetup setup;

    @BeforeEach
    void createPump() throws Exception {
        setup = createPumpWithStock("1000");
    }

    @Test
    void managerReadsDeliveriesAndLotsWithoutCostWhileOwnerSeesIt() throws Exception {
        JsonNode managerDelivery = firstDeliverySeenBy(setup.manager());
        JsonNode ownerDelivery = firstDeliverySeenBy(setup.owner());
        JsonNode managerLot = json(perform(get("/api/inventory/{pumpId}/tanks/{tankId}/lots", setup.pumpId(),
                setup.tank().getId()), setup.manager()).andExpect(status().isOk())).get(0);

        assertThat(managerDelivery.get("costPricePerUnit").isNull()).isTrue();
        assertThat(managerDelivery.get("totalCost").isNull()).isTrue();
        assertThat(managerDelivery.get("quantityDelivered").decimalValue()).isEqualByComparingTo("1000");
        assertThat(managerLot.get("costPricePerUnit").isNull()).isTrue();
        assertThat(managerLot.get("remainingQuantity").decimalValue()).isEqualByComparingTo("1000");
        assertThat(ownerDelivery.get("costPricePerUnit").decimalValue()).isEqualByComparingTo("90.00");
    }

    @Test
    void managerCannotSetAFuelPriceButStillSeesTheCurrentOne() throws Exception {
        perform(post("/api/pumps/{pumpId}/fuel-prices", setup.pumpId()), setup.manager(),
                Map.of("fuelType", "PETROL", "pricePerUnit", new BigDecimal("101.00"), "confirmed", true))
                .andExpect(status().isForbidden());

        JsonNode current = json(perform(get("/api/pumps/{pumpId}/fuel-prices/current", setup.pumpId()), setup.manager())
                .andExpect(status().isOk()));
        assertThat(current.get(0).get("pricePerUnit").decimalValue()).isEqualByComparingTo("100.00");
    }

    private JsonNode firstDeliverySeenBy(User viewer) throws Exception {
        return json(perform(get("/api/inventory/{pumpId}/deliveries", setup.pumpId()), viewer)
                .andExpect(status().isOk())).get("content").get(0);
    }
}
