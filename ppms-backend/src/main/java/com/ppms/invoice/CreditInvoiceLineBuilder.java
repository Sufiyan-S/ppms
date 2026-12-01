package com.ppms.invoice;

import com.ppms.ancillary.AncillaryProduct;
import com.ppms.ancillary.AncillaryProductQueryService;
import com.ppms.ancillary.AncillarySale;
import com.ppms.shift.ShiftCreditEntry;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Turns credit sales into invoice lines: fuel outside GST, ancillary products with their GST split. */
final class CreditInvoiceLineBuilder {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int MAX_DESCRIPTION_LENGTH = 300;

    private CreditInvoiceLineBuilder() {
    }

    /** What earlier credit notes took off one sale: their amount and the quantity returned with them. */
    record Credited(BigDecimal amount, BigDecimal returnedQuantity) {
        static final Credited NOTHING = new Credited(BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** A sale is billed at what is left of it after earlier credit notes; a sale credited in full is left out. */
    static List<CreditInvoiceLine> fuelLines(List<ShiftCreditEntry> entries, Map<Long, Credited> creditedById) {
        return entries.stream()
                .map(entry -> {
                    BigDecimal billed = entry.getAmount()
                            .subtract(creditedById.getOrDefault(entry.getId(), Credited.NOTHING).amount())
                            .setScale(2, RoundingMode.HALF_UP);
                    return billed.signum() <= 0 ? null : CreditInvoiceLine.builder()
                            .lineType(InvoiceLineType.FUEL)
                            .sourceId(entry.getId())
                            .saleDate(entry.getSaleDate())
                            .billNo(entry.getBillNo())
                            .description(fuelDescription(entry))
                            .vehicleRegistration(entry.getVehicleRegistration())
                            .cgst(ZERO)
                            .sgst(ZERO)
                            .igst(ZERO)
                            .lineTotal(billed)
                            .build();
                })
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * Counter sales are rung up at a tax-inclusive price and usually store no GST amount; then the GST
     * is taken out of the price paid at the rate stored on the sale, so the invoice total still equals what was charged.
     * A sale with earlier credit notes is billed at what is left of the price, less the units returned.
     */
    static List<CreditInvoiceLine> ancillaryLines(List<AncillarySale> sales, Map<Long, AncillaryProduct> productsById,
                                                  boolean sameState, Map<Long, Credited> creditedById) {
        return sales.stream()
                .map(sale -> ancillaryLine(sale, productsById.get(sale.getProductId()), sameState,
                        creditedById.getOrDefault(sale.getId(), Credited.NOTHING)))
                .filter(Objects::nonNull)
                .toList();
    }

    private static CreditInvoiceLine ancillaryLine(AncillarySale sale, AncillaryProduct product, boolean sameState,
                                                   Credited credited) {
        BigDecimal gstRate = sale.getGstRatePercent().setScale(2, RoundingMode.HALF_UP);
        BigDecimal pricePaid = sale.getTotalWithGst().setScale(2, RoundingMode.HALF_UP);
        BigDecimal billed = pricePaid.subtract(credited.amount()).setScale(2, RoundingMode.HALF_UP);
        if (billed.signum() <= 0) {
            return null;
        }
        BigDecimal taxableValue;
        BigDecimal gstAmount;
        if (sale.getGstAmount().signum() > 0) {
            taxableValue = sale.getTotalAmount().multiply(billed).divide(pricePaid, 2, RoundingMode.HALF_UP);
            gstAmount = billed.subtract(taxableValue);
        } else {
            taxableValue = billed.multiply(HUNDRED).divide(HUNDRED.add(gstRate), 2, RoundingMode.HALF_UP);
            gstAmount = billed.subtract(taxableValue);
        }
        int quantity = billedQuantity(sale.getQuantityUnits(), credited.returnedQuantity());
        GstTaxSplit split = GstTaxSplit.of(gstAmount, sameState);
        return CreditInvoiceLine.builder()
                .lineType(InvoiceLineType.ANCILLARY)
                .sourceId(sale.getId())
                .saleDate(sale.getSaleDate())
                .billNo(sale.getBillNo())
                .description(limitLength(AncillaryProductQueryService.buildDisplayName(product)))
                .hsnCode(product.getHsnCode())
                .quantity(quantity)
                .rate(taxableValue.divide(new BigDecimal(quantity), 2, RoundingMode.HALF_UP))
                .taxableValue(taxableValue)
                .gstRate(gstRate)
                .cgst(split.cgst())
                .sgst(split.sgst())
                .igst(split.igst())
                .lineTotal(taxableValue.add(gstAmount))
                .build();
    }

    /** Units still kept by the client; a sale whose units all came back but some price stays shows its sold units. */
    private static int billedQuantity(int soldUnits, BigDecimal returnedQuantity) {
        int kept = soldUnits - returnedQuantity.intValue();
        return kept > 0 ? kept : soldUnits;
    }

    private static String fuelDescription(ShiftCreditEntry entry) {
        String fuel = entry.getFuelType() != null ? entry.getFuelType() : "Fuel";
        if (entry.getDescription() == null || entry.getDescription().isBlank()) {
            return fuel;
        }
        return limitLength(fuel + " – " + entry.getDescription().trim());
    }

    private static String limitLength(String text) {
        return text.length() <= MAX_DESCRIPTION_LENGTH ? text : text.substring(0, MAX_DESCRIPTION_LENGTH);
    }
}
