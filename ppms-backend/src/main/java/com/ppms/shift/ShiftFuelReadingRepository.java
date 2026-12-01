package com.ppms.shift;

import com.ppms.fuel.FuelType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface ShiftFuelReadingRepository extends JpaRepository<ShiftFuelReading, Long> {

    List<ShiftFuelReading> findByShiftId(Long shiftId);

    void deleteByShiftId(Long shiftId);

    /** Batch fetch for balance sheet generation — avoids N+1 across multiple shifts */
    List<ShiftFuelReading> findByShiftIdIn(java.util.Collection<Long> shiftIds);

    /** Opening readings of shifts not yet closed whose nozzles draw from the tank; their sales have not left its stock. */
    @Query("""
            SELECT r FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND r.tankId = :tankId
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY r.nozzleId
            """)
    List<ShiftFuelReading> findOpenShiftReadingsByTankId(@Param("tankId") Long tankId);

    /** Readings of the pump's shifts not yet closed that sell the fuel, by shift and nozzle. */
    @Query("""
            SELECT r FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND s.pumpId = :pumpId AND r.fuelType = :fuelType
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY r.shiftId, r.nozzleId
            """)
    List<ShiftFuelReading> findOpenShiftReadingsByPumpIdAndFuelType(@Param("pumpId") Long pumpId,
                                                                    @Param("fuelType") FuelType fuelType);

    /**
     * Tank-linked readings of the pump's shifts that were dispensing at some moment of the window: opened before it ends
     * and still open, or closed at or after it starts. Each row is [reading, status, opened at, closed at, end time].
     */
    @Query("""
            SELECT r, s.status, s.actualStartTime, s.closedAt, s.actualEndTime FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND s.pumpId = :pumpId AND r.tankId IS NOT NULL
              AND s.actualStartTime < :to
              AND (s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
                   OR COALESCE(s.closedAt, s.actualEndTime) >= :from)
            """)
    List<Object[]> findTankReadingsOfShiftsDispensingBetween(@Param("pumpId") Long pumpId,
                                                             @Param("from") OffsetDateTime from,
                                                             @Param("to") OffsetDateTime to);

    /** Shifts of the pump that sold litres no delivery covers yet; one row: [shift count, litres]. */
    @Query("""
            SELECT COUNT(DISTINCT r.shiftId), COALESCE(SUM(r.stockShortfallLitres), 0) FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND s.pumpId = :pumpId AND r.stockShortfallLitres > 0
            """)
    List<Object[]> summariseUncoveredShortfallsByPumpId(@Param("pumpId") Long pumpId);

    /**
     * Readings of the nozzle whose meter range may share litres with opening–closing: a shift still open from below
     * closing, a closed one running over part of the range, or one that rolled over and ended above opening.
     */
    @Query("""
            SELECT r FROM ShiftFuelReading r
            WHERE r.nozzleId = :nozzleId
              AND ((r.startReading < :closing AND (r.endReading IS NULL OR r.endReading > :opening))
                   OR (r.endReading < r.startReading AND r.endReading > :opening))
            """)
    List<ShiftFuelReading> findReadingsOfNozzleSharingRange(@Param("nozzleId") Long nozzleId,
                                                             @Param("opening") BigDecimal opening,
                                                             @Param("closing") BigDecimal closing);

    /** Closed readings of the nozzle on shifts that started before the moment, latest first; each row: [reading, shift date]. */
    @Query("""
            SELECT r, s.shiftDate FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND r.nozzleId = :nozzleId AND r.endReading IS NOT NULL
              AND s.actualStartTime < :moment
            ORDER BY s.actualStartTime DESC, s.id DESC
            """)
    List<Object[]> findReadingsOfNozzleStartedBefore(@Param("nozzleId") Long nozzleId,
                                                     @Param("moment") OffsetDateTime moment,
                                                     Pageable pageable);

    /** Readings of the nozzle on shifts that started after the moment, earliest first; each row: [reading, shift date]. */
    @Query("""
            SELECT r, s.shiftDate FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND r.nozzleId = :nozzleId AND s.actualStartTime > :moment
            ORDER BY s.actualStartTime ASC, s.id ASC
            """)
    List<Object[]> findReadingsOfNozzleStartedAfter(@Param("nozzleId") Long nozzleId,
                                                    @Param("moment") OffsetDateTime moment,
                                                    Pageable pageable);

    /** Readings of the tank with litres no delivery covers yet, on shifts closed before the moment. */
    @Query("""
            SELECT r FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND r.tankId = :tankId AND r.stockShortfallLitres > 0
              AND COALESCE(s.closedAt, s.actualEndTime) < :moment
            """)
    List<ShiftFuelReading> findUncoveredShortfallsByTankIdClosedBefore(@Param("tankId") Long tankId,
                                                                       @Param("moment") OffsetDateTime moment);

    /** Readings of the tank with litres not yet covered by a delivery, oldest shift first. */
    @Query("""
            SELECT r FROM ShiftFuelReading r, Shift s
            WHERE r.shiftId = s.id AND r.tankId = :tankId AND r.stockShortfallLitres > 0
            ORDER BY s.actualStartTime, r.id
            """)
    List<ShiftFuelReading> findUncoveredShortfallsByTankId(@Param("tankId") Long tankId);
}
