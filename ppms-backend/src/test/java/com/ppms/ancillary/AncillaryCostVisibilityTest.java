package com.ppms.ancillary;

import com.ppms.common.dto.PagedResponse;
import com.ppms.common.idempotency.IdempotencyService;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Product purchase cost reaches only the owner and admins; managers and operators still see stock and price. */
class AncillaryCostVisibilityTest {

    private static final Long PUMP_ID = 4L;
    private static final Long PRODUCT_ID = 9L;
    private static final User OWNER = User.builder().id(1L).role(UserRole.OWNER).build();
    private static final User MANAGER = User.builder().id(2L).role(UserRole.MANAGER).build();
    private static final User OPERATOR = User.builder().id(3L).role(UserRole.OPERATOR).build();

    private final AncillaryStockDeliveryRepository deliveryRepository = mock(AncillaryStockDeliveryRepository.class);
    private final AncillaryProductQueryService queryService = mock(AncillaryProductQueryService.class);
    private final AncillaryProductController controller = new AncillaryProductController(
            mock(AncillaryProductRepository.class), mock(AncillaryProductPriceRepository.class), deliveryRepository,
            mock(AncillaryProductAccessService.class), queryService, mock(AncillaryInventoryWorkflowService.class),
            mock(IdempotencyService.class));

    @Test
    void productListHidesCostFromManagerAndOperatorButKeepsStockAndPrice() {
        when(queryService.getProducts(PUMP_ID)).thenReturn(List.of(product()));

        for (User viewer : List.of(MANAGER, OPERATOR)) {
            AncillaryProductResponse shown = controller.getProducts(PUMP_ID, viewer).getBody().get(0);

            assertThat(shown.getFifoCostPricePerUnit()).isNull();
            assertThat(shown.getActiveFifoLots()).singleElement().satisfies(lot -> {
                assertThat(lot.getCostPricePerUnit()).isNull();
                assertThat(lot.getRemainingQuantity()).isEqualTo(6);
            });
            assertThat(shown.getCurrentSellingPricePerUnit()).isEqualByComparingTo("350.00");
            assertThat(shown.getCurrentStockUnits()).isEqualTo(6);
        }
        AncillaryProductResponse ownerView = controller.getProducts(PUMP_ID, OWNER).getBody().get(0);
        assertThat(ownerView.getFifoCostPricePerUnit()).isEqualByComparingTo("280.00");
        assertThat(ownerView.getActiveFifoLots().get(0).getCostPricePerUnit()).isEqualByComparingTo("280.00");
    }

    @Test
    void productWithoutLotsStillLosesItsCost() {
        AncillaryProductResponse noLots = product().toBuilder().activeFifoLots(null).build();

        assertThat(noLots.withoutCost().getActiveFifoLots()).isNull();
        assertThat(noLots.withoutCost().getFifoCostPricePerUnit()).isNull();
    }

    @Test
    void lotsHideCostFromManager() {
        AncillaryLotDetailResponse lot = AncillaryLotDetailResponse.builder()
                .id(5L).costPricePerUnit(new BigDecimal("280.00")).remainingQuantity(6).originalQuantity(10).build();
        when(queryService.getActiveLots(PRODUCT_ID)).thenReturn(List.of(lot));

        AncillaryLotDetailResponse managerView = controller.getActiveLots(PUMP_ID, PRODUCT_ID, MANAGER).getBody().get(0);

        assertThat(managerView.getCostPricePerUnit()).isNull();
        assertThat(managerView.getRemainingQuantity()).isEqualTo(6);
        assertThat(controller.getActiveLots(PUMP_ID, PRODUCT_ID, OWNER).getBody().get(0).getCostPricePerUnit())
                .isEqualByComparingTo("280.00");
    }

    @Test
    void stockInHistoryHidesCostAndPurchaseTaxFromManager() {
        when(deliveryRepository.findByPumpIdOrderByDeliveryDateDescCreatedAtDesc(eq(PUMP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(stockIn())));

        AncillaryStockDelivery managerView = controller.getDeliveries(PUMP_ID, 0, 50, MANAGER).getBody().content().get(0);
        PagedResponse<AncillaryStockDelivery> ownerPage = controller.getDeliveries(PUMP_ID, 0, 50, OWNER).getBody();

        assertThat(managerView.getCostPricePerUnit()).isNull();
        assertThat(managerView.getGstTaxableValue()).isNull();
        assertThat(managerView.getCgstAmount()).isNull();
        assertThat(managerView.getSgstAmount()).isNull();
        assertThat(managerView.getIgstAmount()).isNull();
        assertThat(managerView.getQuantityUnits()).isEqualTo(10);
        assertThat(managerView.getInvoiceReference()).isEqualTo("BILL-7");
        assertThat(managerView.isBackfilled()).isTrue();
        assertThat(ownerPage.content().get(0).getCostPricePerUnit()).isEqualByComparingTo("280.00");
    }

    private static AncillaryProductResponse product() {
        return AncillaryProductResponse.builder()
                .id(PRODUCT_ID).pumpId(PUMP_ID).name("Engine oil").currentStockUnits(6)
                .fifoCostPricePerUnit(new BigDecimal("280.00"))
                .activeFifoLots(List.of(AncillaryProductResponse.FifoLotSummary.builder()
                        .remainingQuantity(6).originalQuantity(10).costPricePerUnit(new BigDecimal("280.00")).build()))
                .currentSellingPricePerUnit(new BigDecimal("350.00"))
                .build();
    }

    private static AncillaryStockDelivery stockIn() {
        return AncillaryStockDelivery.builder()
                .id(7L).productId(PRODUCT_ID).pumpId(PUMP_ID).quantityUnits(10)
                .costPricePerUnit(new BigDecimal("280.00")).deliveryDate(LocalDate.of(2026, 11, 20))
                .invoiceReference("BILL-7").gstTaxableValue(new BigDecimal("2800.00"))
                .cgstAmount(new BigDecimal("252.00")).sgstAmount(new BigDecimal("252.00")).igstAmount(BigDecimal.ZERO)
                .loggedByUserId(1L).isBackfilled(true)
                .build();
    }
}
