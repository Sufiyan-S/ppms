package com.ppms.inventory;

import com.ppms.fuel.FuelType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * The share of a supplier's credit note for litres already used from a lot. It is dated on the credit note and lowers
 * that day's cost of goods, so the days that used the fuel keep the cost they were closed with.
 */
@Entity
@Table(name = "fuel_cost_adjustments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FuelCostAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pump_id", nullable = false)
    private Long pumpId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "fuel_type", nullable = false)
    private FuelType fuelType;

    @Column(name = "tank_id")
    private Long tankId;

    @Column(name = "shortage_claim_id", nullable = false)
    private Long shortageClaimId;

    @Column(name = "adjustment_date", nullable = false)
    private LocalDate adjustmentDate;

    /** Litres already used from the lot when the credit note came. */
    @Column(name = "litres", nullable = false)
    private BigDecimal litres;

    /** Negative: the cost those litres no longer carry. */
    @Column(name = "amount", nullable = false)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = OffsetDateTime.now();
    }
}
