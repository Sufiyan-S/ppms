package com.ppms.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Data
public class RecordDeliveryRequest {

    @NotNull(message = "Tank is required")
    private Long tankId;

    /** Left out to book the delivery to the pump's default supplier. */
    private Long supplierId;

    @NotNull(message = "Quantity delivered is required")
    @DecimalMin(value = "0.001", message = "Quantity must be greater than 0")
    private BigDecimal quantityDelivered;

    /** Required from an owner or admin; a manager must leave it out and the tank's last cost is used. */
    @DecimalMin(value = "0.0001", message = "Cost price must be greater than 0")
    private BigDecimal costPricePerUnit;

    @NotNull(message = "Delivery date is required")
    private LocalDate deliveryDate;

    @NotBlank(message = "Invoice reference is required")
    private String invoiceReference;

    /** Actual bill total (optional — may include freight, taxes, other charges). */
    @DecimalMin(value = "0.01", message = "Bill total must be greater than 0")
    private BigDecimal billTotal;

    /** When the tanker unloaded, on the delivery date; defaults to now for today and to the day's start for an earlier day. */
    private OffsetDateTime unloadedAt;

    @NotNull(message = "Receipt check is required")
    @Valid
    private ReceiptCheckRequest receiptCheck;
}
