package com.ppms.inventory;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Data
@Builder(toBuilder = true)
public class TankerDeliveryResponse {

    private Long id;
    private Long pumpId;
    private Long tankId;
    private String tankIdentifier;
    private String fuelType;
    /** Null when the delivery is not booked to a supplier. */
    private Long supplierId;
    private String supplierName;
    private BigDecimal quantityDelivered;
    private BigDecimal costPricePerUnit;
    private BigDecimal totalCost;
    /** Actual bill amount as entered by the user. Null if not provided. May differ from totalCost due to freight or other charges. */
    private BigDecimal billTotal;
    /** Name of the tanker (truck) that made this delivery. Null for legacy deliveries. */
    private String tankerName;
    private OffsetDateTime deliveryDate;
    private OffsetDateTime unloadedAt;
    /** True when the invoice's bill total differs from its lines' quantity × cost; a warning, the bill is kept. */
    private boolean billTotalDiffersFromLines;
    private String invoiceReference;
    private String loggedByUserName;
    private OffsetDateTime createdAt;
    private String checkStatus;
    private boolean densityFlagged;
    /** Null for deliveries recorded before receipt checks existed. */
    private ReceiptCheckResponse receiptCheck;
    private Long shortageClaimId;
    private String shortageClaimStatus;

    public TankerDeliveryResponse withoutCost() {
        return toBuilder().costPricePerUnit(null).totalCost(null).billTotal(null).build();
    }
}
