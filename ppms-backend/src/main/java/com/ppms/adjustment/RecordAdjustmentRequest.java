package com.ppms.adjustment;

import com.ppms.inventory.RecordDipCheckRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class RecordAdjustmentRequest {

    /**
     * RESET — the meter was reset to 0.
     * METER_REPLACED — a new meter was fitted, starting at newMeterStartReading.
     */
    @NotBlank(message = "adjustmentType is required: RESET or METER_REPLACED")
    private String adjustmentType;

    /** The last number the old meter showed before the reset or replacement. */
    @NotNull(message = "The old meter's final reading is required")
    @DecimalMin(value = "0", message = "The old meter's final reading cannot be negative")
    private BigDecimal oldMeterFinalReading;

    /** Required for METER_REPLACED. Ignored for RESET (backend forces 0). */
    @DecimalMin(value = "0", message = "The new meter's start reading cannot be negative")
    private BigDecimal newMeterStartReading;

    /** METER_REPLACED only, optional: the new meter's maximum value when it differs from the old one's. */
    @DecimalMin(value = "0", inclusive = false, message = "The new meter's maximum value must be above 0")
    private BigDecimal newMeterMaxValue;

    @NotBlank(message = "reason is required")
    private String reason;

    /** The dip check of the nozzle's tank taken with the adjustment; recorded when the adjustment is submitted. */
    @NotNull(message = "A dip check of the nozzle's tank is required")
    @Valid
    private RecordDipCheckRequest dipCheck;
}
