package com.ppms.invoice;

import com.ppms.ancillary.AncillarySale;
import com.ppms.ancillary.AncillaryStockDelivery;
import com.ppms.transaction.TransactionPaymentMode;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** The month's figures behind the GST summary, each read with one query. */
public interface GstSummaryRepository extends Repository<CreditInvoice, Long> {

    /**
     * [taxable value, CGST, SGST, IGST] of counter-product lines on invoices issued in the period, cancelled later or
     * not: a cancellation is taken off in the month it happens, so a filed month stays as filed.
     */
    @Query("""
            SELECT COALESCE(SUM(l.taxableValue), 0), COALESCE(SUM(l.cgst), 0), COALESCE(SUM(l.sgst), 0),
                   COALESCE(SUM(l.igst), 0)
            FROM CreditInvoiceLine l, CreditInvoice i
            WHERE l.invoiceId = i.id AND i.pumpId = :pumpId
              AND i.issuedOn BETWEEN :from AND :to AND l.lineType = com.ppms.invoice.InvoiceLineType.ANCILLARY
            """)
    List<Object[]> sumInvoicedCounterProductTax(@Param("pumpId") Long pumpId, @Param("from") LocalDate from,
                                                @Param("to") LocalDate to);

    /** [taxable value, CGST, SGST, IGST] of counter-product lines on invoices cancelled from :from up to :until. */
    @Query("""
            SELECT COALESCE(SUM(l.taxableValue), 0), COALESCE(SUM(l.cgst), 0), COALESCE(SUM(l.sgst), 0),
                   COALESCE(SUM(l.igst), 0)
            FROM CreditInvoiceLine l, CreditInvoice i
            WHERE l.invoiceId = i.id AND i.pumpId = :pumpId AND i.status = com.ppms.invoice.CreditInvoiceStatus.CANCELLED
              AND i.cancelledAt >= :from AND i.cancelledAt < :until
              AND l.lineType = com.ppms.invoice.InvoiceLineType.ANCILLARY
            """)
    List<Object[]> sumCancelledCounterProductTax(@Param("pumpId") Long pumpId, @Param("from") OffsetDateTime from,
                                                 @Param("until") OffsetDateTime until);

    /** Counter sales on credit dated in the period that no issued invoice bills yet. */
    @Query("""
            SELECT s FROM AncillarySale s
            WHERE s.pumpId = :pumpId AND s.saleDate BETWEEN :from AND :to AND s.paymentMode = :creditMode
              AND NOT EXISTS (SELECT 1 FROM CreditInvoiceLine l WHERE l.isActive = true
                              AND l.lineType = com.ppms.invoice.InvoiceLineType.ANCILLARY AND l.sourceId = s.id)
            """)
    List<AncillarySale> findUninvoicedCreditCounterSales(@Param("pumpId") Long pumpId, @Param("from") LocalDate from,
                                                         @Param("to") LocalDate to,
                                                         @Param("creditMode") TransactionPaymentMode creditMode);

    /** [taxable value, CGST, SGST, IGST] of GST credit notes issued in the period for counter-product lines. */
    @Query("""
            SELECT COALESCE(SUM(n.taxableValue), 0), COALESCE(SUM(n.cgst), 0), COALESCE(SUM(n.sgst), 0),
                   COALESCE(SUM(n.igst), 0)
            FROM GstCreditNote n
            WHERE n.pumpId = :pumpId AND n.issuedOn BETWEEN :from AND :to
              AND n.lineType = com.ppms.invoice.InvoiceLineType.ANCILLARY
            """)
    List<Object[]> sumCreditNoteCounterProductTax(@Param("pumpId") Long pumpId, @Param("from") LocalDate from,
                                                  @Param("to") LocalDate to);

    /** Counter sales paid on the spot; credit sales are taxed through the invoice that bills them. */
    @Query("""
            SELECT s FROM AncillarySale s
            WHERE s.pumpId = :pumpId AND s.saleDate BETWEEN :from AND :to
              AND s.paymentMode <> :creditMode
            """)
    List<AncillarySale> findPaidCounterSales(@Param("pumpId") Long pumpId, @Param("from") LocalDate from,
                                             @Param("to") LocalDate to,
                                             @Param("creditMode") TransactionPaymentMode creditMode);

    /** What the fuel sold on closed shifts dated in the period is worth; fuel is outside GST. */
    @Query("""
            SELECT COALESCE(SUM(r.salesAmount), 0) FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND s.pumpId = :pumpId AND s.shiftDate BETWEEN :from AND :to
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
              AND r.salesAmount IS NOT NULL
            """)
    BigDecimal sumFuelSales(@Param("pumpId") Long pumpId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("""
            SELECT d FROM AncillaryStockDelivery d
            WHERE d.pumpId = :pumpId AND d.gstInvoiceDate BETWEEN :from AND :to
            ORDER BY d.gstInvoiceDate, d.id
            """)
    List<AncillaryStockDelivery> findPurchasesWithGst(@Param("pumpId") Long pumpId, @Param("from") LocalDate from,
                                                      @Param("to") LocalDate to);
}
