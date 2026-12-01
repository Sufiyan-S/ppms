package com.ppms.inventory;

import com.ppms.common.dto.PagedResponse;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Fuel purchase cost and the shortage claim amounts worked out from it reach only the owner and admins. */
class InventoryCostVisibilityTest {

    private static final Long PUMP_ID = 4L;
    private static final Long TANK_ID = 8L;
    private static final User OWNER = User.builder().id(1L).role(UserRole.OWNER).build();
    private static final User MANAGER = User.builder().id(2L).role(UserRole.MANAGER).build();

    private final InventoryWorkflowService workflowService = mock(InventoryWorkflowService.class);
    private final InventoryQueryService queryService = mock(InventoryQueryService.class);
    private final ShortageClaimQueryService claimQueryService = mock(ShortageClaimQueryService.class);
    private final InventoryController inventoryController = new InventoryController(workflowService, queryService,
            mock(WetStockReconciliationService.class), mock(DeliveryReceiptService.class));
    private final ShortageClaimController claimController = new ShortageClaimController(claimQueryService,
            mock(ShortageClaimService.class));

    @Test
    void deliveryHistoryShowsCostToOwnerOnly() {
        when(queryService.getDeliveries(PUMP_ID, 0, 50)).thenReturn(
                new PagedResponse<>(List.of(delivery()), 0, 50, 1, 1, false, false));

        TankerDeliveryResponse ownerView = inventoryController.getDeliveries(PUMP_ID, 0, 50, OWNER).getBody().content().get(0);
        TankerDeliveryResponse managerView = inventoryController.getDeliveries(PUMP_ID, 0, 50, MANAGER).getBody().content().get(0);

        assertThat(ownerView.getCostPricePerUnit()).isEqualByComparingTo("90.00");
        assertThat(ownerView.getTotalCost()).isEqualByComparingTo("90000.00");
        assertThat(ownerView.getBillTotal()).isEqualByComparingTo("90500.00");
        assertThat(managerView.getCostPricePerUnit()).isNull();
        assertThat(managerView.getTotalCost()).isNull();
        assertThat(managerView.getBillTotal()).isNull();
        assertThat(managerView.getQuantityDelivered()).isEqualByComparingTo("1000");
        assertThat(managerView.getInvoiceReference()).isEqualTo("INV-1");
    }

    @Test
    void deliveryRecordedByManagerComesBackWithoutCost() {
        when(workflowService.recordDelivery(any(), any(), any())).thenReturn(delivery());
        when(workflowService.recordBatchDelivery(any(), any(), any())).thenReturn(List.of(delivery()));
        when(workflowService.updateDelivery(any(), any(), any(), any())).thenReturn(delivery());

        assertThat(inventoryController.recordDelivery(PUMP_ID, new RecordDeliveryRequest(), MANAGER)
                .getBody().getCostPricePerUnit()).isNull();
        assertThat(inventoryController.recordBatchDelivery(PUMP_ID, new RecordBatchDeliveryRequest(), MANAGER)
                .getBody().get(0).getCostPricePerUnit()).isNull();
        assertThat(inventoryController.updateDelivery(PUMP_ID, 3L, new UpdateDeliveryRequest(), MANAGER)
                .getBody().getCostPricePerUnit()).isNull();
        assertThat(inventoryController.recordDelivery(PUMP_ID, new RecordDeliveryRequest(), OWNER)
                .getBody().getCostPricePerUnit()).isEqualByComparingTo("90.00");
    }

    @Test
    void latestInvoiceLinesHideCostFromManager() {
        when(queryService.getLatestInvoiceLines(PUMP_ID)).thenReturn(List.of(delivery()));

        assertThat(inventoryController.getLatestInvoiceLines(PUMP_ID, MANAGER).getBody().get(0).getTotalCost()).isNull();
        assertThat(inventoryController.getLatestInvoiceLines(PUMP_ID, OWNER).getBody().get(0).getTotalCost())
                .isEqualByComparingTo("90000.00");
    }

    @Test
    void tankLotsHideCostFromManagerButKeepQuantities() {
        InventoryLotDetailResponse lot = InventoryLotDetailResponse.builder()
                .id(5L).costPricePerUnit(new BigDecimal("90.00")).remainingQuantity(new BigDecimal("400"))
                .originalQuantity(new BigDecimal("1000")).status("ACTIVE").build();
        when(queryService.getActiveTankLots(PUMP_ID, TANK_ID)).thenReturn(List.of(lot));

        InventoryLotDetailResponse managerView = inventoryController.getActiveTankLots(PUMP_ID, TANK_ID, MANAGER).getBody().get(0);

        assertThat(managerView.getCostPricePerUnit()).isNull();
        assertThat(managerView.getRemainingQuantity()).isEqualByComparingTo("400");
        assertThat(inventoryController.getActiveTankLots(PUMP_ID, TANK_ID, OWNER).getBody().get(0).getCostPricePerUnit())
                .isEqualByComparingTo("90.00");
    }

    @Test
    void shortageClaimsHideTheirAmountsFromManagerButKeepLitres() {
        ShortageClaimListResponse claims = new ShortageClaimListResponse(
                new PagedResponse<>(List.of(claim()), 0, 20, 1, 1, false, false),
                new ShortageClaimListResponse.Totals(1, new BigDecimal("4500.00"), 2, new BigDecimal("900.00"), 0));
        when(claimQueryService.listClaims(PUMP_ID, null, 0, 20)).thenReturn(claims);
        when(claimQueryService.getClaim(PUMP_ID, 6L)).thenReturn(claim());

        ShortageClaimListResponse managerList = claimController.listClaims(PUMP_ID, null, 0, 20, MANAGER).getBody();
        ShortageClaimResponse managerClaim = claimController.getClaim(PUMP_ID, 6L, MANAGER).getBody();

        assertThat(managerList.totals().openAmount()).isNull();
        assertThat(managerList.totals().settledAmount()).isNull();
        assertThat(managerList.totals().openCount()).isEqualTo(1);
        assertThat(managerList.claims().content().get(0).claimAmount()).isNull();
        assertThat(managerClaim.pricePerLitre()).isNull();
        assertThat(managerClaim.claimAmount()).isNull();
        assertThat(managerClaim.creditNoteAmount()).isNull();
        assertThat(managerClaim.shortLitres()).isEqualByComparingTo("50");
        assertThat(claimController.getClaim(PUMP_ID, 6L, OWNER).getBody().claimAmount()).isEqualByComparingTo("4500.00");
    }

    private static TankerDeliveryResponse delivery() {
        return TankerDeliveryResponse.builder()
                .id(3L).pumpId(PUMP_ID).tankId(TANK_ID).fuelType("PETROL")
                .quantityDelivered(new BigDecimal("1000"))
                .costPricePerUnit(new BigDecimal("90.00"))
                .totalCost(new BigDecimal("90000.00"))
                .billTotal(new BigDecimal("90500.00"))
                .invoiceReference("INV-1")
                .build();
    }

    private static ShortageClaimResponse claim() {
        return ShortageClaimResponse.builder()
                .id(6L).shortLitres(new BigDecimal("50")).pricePerLitre(new BigDecimal("90.00"))
                .claimAmount(new BigDecimal("4500.00")).creditNoteAmount(new BigDecimal("4400.00")).status("RAISED")
                .build();
    }
}
