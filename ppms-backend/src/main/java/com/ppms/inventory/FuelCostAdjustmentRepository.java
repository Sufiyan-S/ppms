package com.ppms.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface FuelCostAdjustmentRepository extends JpaRepository<FuelCostAdjustment, Long> {

    List<FuelCostAdjustment> findByPumpIdAndAdjustmentDateBetween(Long pumpId, LocalDate from, LocalDate to);

    Optional<FuelCostAdjustment> findByShortageClaimId(Long shortageClaimId);
}
