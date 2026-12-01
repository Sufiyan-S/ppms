package com.ppms.report;

import com.ppms.common.dto.PagedResponse;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A manager reads the sales and cash side of a balance sheet; cost, profit and dip money stay with the owner and admins. */
class BalanceSheetCostVisibilityTest {

    private static final Long PUMP_ID = 4L;
    private static final Long SHEET_ID = 12L;
    private static final User OWNER = User.builder().id(1L).role(UserRole.OWNER).build();
    private static final User MANAGER = User.builder().id(2L).role(UserRole.MANAGER).build();

    private final BalanceSheetService balanceSheetService = mock(BalanceSheetService.class);
    private final BalanceSheetController controller = new BalanceSheetController(balanceSheetService);

    @Test
    void managerSeesSalesAndCashButNoCostOrProfit() {
        when(balanceSheetService.getById(PUMP_ID, SHEET_ID)).thenReturn(sheet());

        BalanceSheetDetailResponse shown = controller.getById(PUMP_ID, SHEET_ID, MANAGER).getBody();

        assertThat(shown.getTotalCostOfGoods()).isNull();
        assertThat(shown.getTotalGrossProfit()).isNull();
        assertThat(shown.getTotalNetProfit()).isNull();
        assertThat(shown.getTotalDipNetAmount()).isNull();
        assertThat(shown.getDipNetChangeSinceGenerated()).isNull();
        assertThat(shown.getProductSalesProfitChangeSinceGenerated()).isNull();
        assertThat(shown.getFuelLines()).singleElement().satisfies(line -> {
            assertThat(line.getDeliveredCost()).isNull();
            assertThat(line.getCostOfGoods()).isNull();
            assertThat(line.getGrossProfit()).isNull();
            assertThat(line.getDipLossAmount()).isNull();
            assertThat(line.getExpectedRevenue()).isEqualByComparingTo("10000.00");
            assertThat(line.getSoldLitres()).isEqualByComparingTo("100");
        });
        assertThat(shown.getDipPlEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.getMonetaryAmount()).isNull();
            assertThat(entry.getLitres()).isEqualByComparingTo("-5");
        });
        assertThat(shown.getProductSales().getTotalCogs()).isNull();
        assertThat(shown.getProductSales().getGrossProfit()).isNull();
        assertThat(shown.getProductSales().getTotalRevenue()).isEqualByComparingTo("700.00");
        assertThat(shown.getProductSales().getProductLines()).singleElement().satisfies(line -> {
            assertThat(line.getCogs()).isNull();
            assertThat(line.getRevenue()).isEqualByComparingTo("700.00");
        });
        assertThat(shown.getTotalExpectedRevenue()).isEqualByComparingTo("10000.00");
        assertThat(shown.getTotalCashCollected()).isEqualByComparingTo("9000.00");
    }

    @Test
    void ownerSeesTheWholeSheet() {
        when(balanceSheetService.getById(PUMP_ID, SHEET_ID)).thenReturn(sheet());

        BalanceSheetDetailResponse shown = controller.getById(PUMP_ID, SHEET_ID, OWNER).getBody();

        assertThat(shown.getTotalGrossProfit()).isEqualByComparingTo("1000.00");
        assertThat(shown.getFuelLines().get(0).getCostOfGoods()).isEqualByComparingTo("9000.00");
        assertThat(shown.getProductSales().getProductLines().get(0).getCogs()).isEqualByComparingTo("560.00");
    }

    @Test
    void sheetGeneratedByManagerComesBackWithoutProfit() {
        when(balanceSheetService.generate(any(), any(), any())).thenReturn(sheet());

        assertThat(controller.generate(PUMP_ID, new GenerateBalanceSheetRequest(), MANAGER).getBody().getTotalGrossProfit())
                .isNull();
    }

    @Test
    void shiftSheetWithoutDaySectionsLosesProfitToo() {
        BalanceSheetDetailResponse shiftSheet = sheet().toBuilder().productSales(null).dipPlEntries(null).fuelLines(null).build();

        BalanceSheetDetailResponse shown = shiftSheet.withoutCost();

        assertThat(shown.getTotalGrossProfit()).isNull();
        assertThat(shown.getProductSales()).isNull();
        assertThat(shown.getFuelLines()).isNull();
    }

    @Test
    void sheetListHidesProfitFromManager() {
        BalanceSheetSummaryResponse summary = BalanceSheetSummaryResponse.builder()
                .id(SHEET_ID).totalExpectedRevenue(new BigDecimal("10000.00")).totalGrossProfit(new BigDecimal("1000.00")).build();
        when(balanceSheetService.list(eq(PUMP_ID), any(), any(), any(Pageable.class)))
                .thenReturn(new PagedResponse<>(List.of(summary), 0, 20, 1, 1, false, false));

        BalanceSheetSummaryResponse managerView = controller.list(PUMP_ID, null, null, 0, 20, MANAGER).getBody().content().get(0);

        assertThat(managerView.getTotalGrossProfit()).isNull();
        assertThat(managerView.getTotalExpectedRevenue()).isEqualByComparingTo("10000.00");
        assertThat(controller.list(PUMP_ID, null, null, 0, 20, OWNER).getBody().content().get(0).getTotalGrossProfit())
                .isEqualByComparingTo("1000.00");
    }

    private static BalanceSheetDetailResponse sheet() {
        return BalanceSheetDetailResponse.builder()
                .id(SHEET_ID).pumpId(PUMP_ID).reportType("DAY")
                .totalExpectedRevenue(new BigDecimal("10000.00"))
                .totalCashCollected(new BigDecimal("9000.00"))
                .totalCostOfGoods(new BigDecimal("9000.00"))
                .totalGrossProfit(new BigDecimal("1000.00"))
                .totalDipNetAmount(new BigDecimal("-450.00"))
                .totalNetProfit(new BigDecimal("550.00"))
                .dipNetChangeSinceGenerated(new BigDecimal("-10.00"))
                .productSalesProfitChangeSinceGenerated(new BigDecimal("20.00"))
                .fuelLines(List.of(BsFuelLineResponse.builder()
                        .fuelType("PETROL").soldLitres(new BigDecimal("100")).expectedRevenue(new BigDecimal("10000.00"))
                        .deliveredCost(new BigDecimal("90000.00")).costOfGoods(new BigDecimal("9000.00"))
                        .grossProfit(new BigDecimal("1000.00")).dipLossAmount(new BigDecimal("450.00"))
                        .build()))
                .dipPlEntries(List.of(DipPlLineResponse.builder()
                        .type("MAINTENANCE_REMOVAL").litres(new BigDecimal("-5")).monetaryAmount(new BigDecimal("-450.00"))
                        .build()))
                .productSales(BalanceSheetDetailResponse.ProductSalesSummary.builder()
                        .totalRevenue(new BigDecimal("700.00")).totalCogs(new BigDecimal("560.00"))
                        .grossProfit(new BigDecimal("140.00"))
                        .productLines(List.of(BalanceSheetDetailResponse.ProductLine.builder()
                                .productId(9L).productName("Engine oil").unitsSold(2)
                                .revenue(new BigDecimal("700.00")).cogs(new BigDecimal("560.00")).build()))
                        .build())
                .build();
    }
}
