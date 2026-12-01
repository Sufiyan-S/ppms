package com.ppms.inventory;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Data
public class UpdateDeliveryRequest {

    @NotNull(message = "Quantity delivered is required")
    @DecimalMin(value = "0.001", message = "Quantity must be greater than 0")
    private BigDecimal quantityDelivered;

    /** Null is allowed — backend keeps the existing cost price on the delivery. */
    @DecimalMin(value = "0.0001", message = "Cost price must be greater than 0")
    private BigDecimal costPricePerUnit;

    @NotNull(message = "Delivery date is required")
    private LocalDate deliveryDate;

    @NotBlank(message = "Invoice reference is required")
    private String invoiceReference;

    /** Null keeps the invoice's bill total; a value is shared by every line of the invoice. */
    @DecimalMin(value = "0.01", message = "Bill total must be greater than 0")
    private BigDecimal billTotal;

    /** Null keeps the unload time, or the day's default when the date moves. */
    private OffsetDateTime unloadedAt;
}
