package com.ppms.adjustment;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * A meter reset or replacement on a nozzle, recorded with a dip check of the nozzle's tank. It never moves tank stock:
 * the dip check sets the true stock. A manager's adjustment waits for an Owner or Admin. Rows recorded before V66 may
 * be CUSTOM_READING corrections, some with unbilled litres drawn from the tank.
 */
@Entity
@Table(name = "nozzle_reading_adjustments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NozzleReadingAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pump_id", nullable = false)
    private Long pumpId;

    @Column(name = "nozzle_id", nullable = false)
    private Long nozzleId;

    /** RESET or METER_REPLACED; CUSTOM_READING on rows recorded before V66. */
    @Column(name = "adjustment_type", nullable = false)
    private String adjustmentType;

    @Column(name = "fuel_type", nullable = false)
    private String fuelType;

    @Column(name = "previous_reading", nullable = false)
    private BigDecimal previousReading;

    /** The reading the next shift starts from: 0 after a reset, the new meter's start reading after a replacement. */
    @Column(name = "new_reading", nullable = false)
    private BigDecimal newReading;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "recorded_by_user_id", nullable = false)
    private Long recordedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private MeterAdjustmentStatus status = MeterAdjustmentStatus.APPLIED;

    /** Forward CUSTOM_READING rows recorded before V66 only: litres the meter moved on without a sale. */
    @Column(name = "unbilled_litres")
    private BigDecimal unbilledLitres;

    @Column(name = "price_per_litre")
    private BigDecimal pricePerLitre;

    /** unbilledLitres at the selling price of the day. */
    @Column(name = "unbilled_value")
    private BigDecimal unbilledValue;

    /** The drain that took the unbilled litres out of tank stock, once applied. */
    @Column(name = "fuel_dip_entry_id")
    private Long fuelDipEntryId;

    /** The last number the old meter showed; null on adjustments recorded before V66. */
    @Column(name = "old_meter_final_reading")
    private BigDecimal oldMeterFinalReading;

    /** Litres the old meter counted after the last shift closed, up to oldMeterFinalReading; null before V66. */
    @Column(name = "dispensed_after_last_close")
    private BigDecimal dispensedAfterLastClose;

    /** METER_REPLACED only: the new meter's maximum value, when it was given. */
    @Column(name = "new_meter_max_value")
    private BigDecimal newMeterMaxValue;

    /** The dip check of the nozzle's tank taken with the adjustment; null on adjustments recorded before V66. */
    @Column(name = "dip_check_id")
    private Long dipCheckId;

    @Column(name = "reviewed_by_user_id")
    private Long reviewedByUserId;

    @Column(name = "reviewed_at")
    private OffsetDateTime reviewedAt;

    @Column(name = "review_reason", length = 500)
    private String reviewReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = OffsetDateTime.now();
    }
}
