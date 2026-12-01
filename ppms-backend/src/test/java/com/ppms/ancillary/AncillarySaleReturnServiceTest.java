package com.ppms.ancillary;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AncillarySaleReturnServiceTest {

    private static final long PUMP_ID = 3L;
    private static final long SALE_ID = 40L;

    private final AncillarySaleRepository saleRepository = mock(AncillarySaleRepository.class);
    private final AncillaryProductAccessService accessService = mock(AncillaryProductAccessService.class);
    private final AncillaryLotConsumptionRepository consumptionRepository = mock(AncillaryLotConsumptionRepository.class);

    private final AncillarySaleReturnService service = new AncillarySaleReturnService(saleRepository, accessService,
            mock(AncillaryProductRepository.class), consumptionRepository, mock(AncillaryStockLotRepository.class));

    private final AncillaryProduct product = AncillaryProduct.builder().id(5L).pumpId(PUMP_ID).name("Engine Oil")
            .currentStockUnits(2).build();
    private final AncillaryStockLot olderLot = lot(1L, 10, 0);
    private final AncillaryStockLot newerLot = lot(2L, 10, 2);

    @BeforeEach
    void givenSaleTakenFromTwoLots() {
        when(saleRepository.findById(SALE_ID)).thenReturn(Optional.of(AncillarySale.builder().id(SALE_ID).pumpId(PUMP_ID)
                .productId(5L).quantityUnits(6).build()));
        when(accessService.requireProductForPumpForUpdate(5L, PUMP_ID)).thenReturn(product);
        when(accessService.requireLotForPump(1L, PUMP_ID)).thenReturn(olderLot);
        when(accessService.requireLotForPump(2L, PUMP_ID)).thenReturn(newerLot);
        when(consumptionRepository.findBySaleId(SALE_ID)).thenReturn(List.of(
                consumption(100L, 1L, 2), consumption(101L, 2L, 4)));
    }

    @Test
    void returnedUnitsGoBackToTheNewestLotTheSaleTookFromFirst() {
        int restocked = service.restockReturnedUnits(PUMP_ID, SALE_ID, 0, 5);

        assertThat(restocked).isEqualTo(5);
        assertThat(newerLot.getRemainingQuantity()).isEqualTo(6);
        assertThat(olderLot.getRemainingQuantity()).isEqualTo(1);
        assertThat(olderLot.getStatus()).isEqualTo(AncillaryLotStatus.ACTIVE);
        assertThat(product.getCurrentStockUnits()).isEqualTo(7);
    }

    @Test
    void unitsAnEarlierReturnPutBackAreNotPutBackAgain() {
        int restocked = service.restockReturnedUnits(PUMP_ID, SALE_ID, 4, 2);

        assertThat(restocked).isEqualTo(2);
        assertThat(newerLot.getRemainingQuantity()).isEqualTo(2);
        assertThat(olderLot.getRemainingQuantity()).isEqualTo(2);
        assertThat(product.getCurrentStockUnits()).isEqualTo(4);
    }

    private static AncillaryStockLot lot(long id, int original, int remaining) {
        return AncillaryStockLot.builder().id(id).pumpId(PUMP_ID).productId(5L).originalQuantity(original)
                .remainingQuantity(remaining).costPricePerUnit(new BigDecimal("80.00"))
                .status(remaining == 0 ? AncillaryLotStatus.EXHAUSTED : AncillaryLotStatus.ACTIVE).build();
    }

    private static AncillaryLotConsumption consumption(long id, long lotId, int quantity) {
        return AncillaryLotConsumption.builder().id(id).lotId(lotId).saleId(SALE_ID).quantityConsumed(quantity)
                .costPricePerUnit(new BigDecimal("80.00")).build();
    }
}
