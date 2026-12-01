package com.ppms.ancillary;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class SetProductPriceRequest {

    @NotNull(message = "Price per unit is required")
    @DecimalMin(value = "0.01", message = "Price must be at least 0.01")
    private BigDecimal pricePerUnit;

    /** Owner/Admin: the first day the price applies, today or earlier; empty means from now. */
    private LocalDate effectiveFrom;
}
