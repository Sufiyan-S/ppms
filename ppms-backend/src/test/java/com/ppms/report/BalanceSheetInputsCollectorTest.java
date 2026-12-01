package com.ppms.report;

import com.ppms.fuel.FuelType;
import com.ppms.inventory.FuelCostAdjustment;
import com.ppms.inventory.FuelCostAdjustmentRepository;
import com.ppms.inventory.LotConsumptionRepository;
import com.ppms.inventory.TankerDelivery;
import com.ppms.inventory.TankerDeliveryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BalanceSheetInputsCollectorTest {

    private static final long PUMP_ID = 4L;
    private static final LocalDate DAY = LocalDate.of(2026, 11, 28);

    @Mock private TankerDeliveryRepository tankerDeliveryRepository;
    @Mock private LotConsumptionRepository lotConsumptionRepository;
    @Mock private FuelCostAdjustmentRepository costAdjustmentRepository;
    @InjectMocks private BalanceSheetInputsCollector inputs;

    @Test
    void deliveredLitresAreWhatReachedTheTankAndTheInvoicedShortageIsKeptApart() {
        when(tankerDeliveryRepository.findByPumpIdAndDeliveryDateGreaterThanEqualAndDeliveryDateLessThan(anyLong(), any(), any()))
                .thenReturn(List.of(TankerDelivery.builder().fuelType(FuelType.PETROL)
                        .quantityDelivered(new BigDecimal("12000")).receivedLitres(new BigDecimal("11800"))
                        .costPricePerUnit(new BigDecimal("90")).build()));

        BalanceSheetInputsCollector.Deliveries deliveries = inputs.sumDeliveries(PUMP_ID, period());

        assertThat(deliveries.litresByFuel().get(FuelType.PETROL)).isEqualByComparingTo("11800");
        assertThat(deliveries.shortageLitresByFuel().get(FuelType.PETROL)).isEqualByComparingTo("200");
        assertThat(deliveries.costByFuel().get(FuelType.PETROL)).isEqualByComparingTo("1080000");
    }

    @Test
    void aDaysCostOfGoodsCarriesTheCreditNoteAdjustmentsDatedOnIt() {
        when(lotConsumptionRepository.findByShiftIdIn(any())).thenReturn(List.of());
        when(costAdjustmentRepository.findByPumpIdAndAdjustmentDateBetween(PUMP_ID, DAY, DAY))
                .thenReturn(List.of(FuelCostAdjustment.builder().fuelType(FuelType.PETROL)
                        .amount(new BigDecimal("-1525.00")).build()));

        BalanceSheetInputsCollector.CostOfGoods costOfGoods = inputs.sumCostOfGoods(List.of(), PUMP_ID, DAY);

        assertThat(costOfGoods.total()).isEqualByComparingTo("-1525.00");
        assertThat(costOfGoods.byFuel().get(FuelType.PETROL)).isEqualByComparingTo("-1525.00");
    }

    private static ReportPeriod period() {
        OffsetDateTime start = DAY.atStartOfDay().atOffset(ZoneOffset.ofHoursMinutes(5, 30));
        return new ReportPeriod(DAY, start, start.plusDays(1), false);
    }
}
