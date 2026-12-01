package com.ppms.shift;

import com.ppms.fuel.FuelType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ShiftRepository extends JpaRepository<Shift, Long> {

    Optional<Shift> findByIdAndPumpId(Long id, Long pumpId);

    boolean existsByIdAndPumpId(Long id, Long pumpId);

    // Lock order for state changes: shift, then tanks (by id), then inventory lots.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Shift s WHERE s.id = :id AND s.pumpId = :pumpId")
    Optional<Shift> findByIdAndPumpIdForUpdate(@Param("id") Long id, @Param("pumpId") Long pumpId);

    /** Nozzles of the list that another shift started on after the given moment. */
    @Query("""
            SELECT DISTINCT sn.nozzleId FROM ShiftNozzle sn, Shift s
            WHERE sn.shiftId = s.id AND sn.nozzleId IN :nozzleIds AND s.id <> :shiftId AND s.actualStartTime > :startedAfter
            """)
    List<Long> findNozzlesUsedByLaterShifts(@Param("shiftId") Long shiftId, @Param("nozzleIds") Collection<Long> nozzleIds,
                                            @Param("startedAfter") OffsetDateTime startedAfter);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Shift s WHERE s.id = :id")
    Optional<Shift> findByIdForUpdate(@Param("id") Long id);

    // Active shifts for a pump (OPEN or OPEN_OVERDUE)
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY s.actualStartTime DESC
            """)
    List<Shift> findActiveShiftsByPump(Long pumpId);

    // Check if a nozzle already has an open shift — enforces one operator per nozzle at a time.
    // Queries via the shift_nozzles join table.
    @Query("""
            SELECT s FROM Shift s
            JOIN ShiftNozzle sn ON sn.shiftId = s.id
            WHERE sn.nozzleId = :nozzleId
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    Optional<Shift> findOpenShiftByNozzle(@Param("nozzleId") Long nozzleId);

    // Check if operator already has an open shift (Rule 27)
    @Query("""
            SELECT s FROM Shift s
            WHERE s.operatorId = :operatorId
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    Optional<Shift> findOpenShiftByOperator(Long operatorId);

    // Recent shifts for a pump (for history display — unbounded, kept for internal use)
    List<Shift> findByPumpIdOrderByActualStartTimeDesc(Long pumpId);

    // Paginated version for the API — prevents unbounded result sets on busy pumps
    Page<Shift> findByPumpIdOrderByActualStartTimeDesc(Long pumpId, Pageable pageable);

    Page<Shift> findByPumpIdAndShiftDateBetweenOrderByActualStartTimeDesc(
            Long pumpId, LocalDate from, LocalDate to, Pageable pageable);

    Page<Shift> findByPumpIdAndShiftDateBetweenAndDiscrepancyTypeInOrderByActualStartTimeDesc(
            Long pumpId, LocalDate from, LocalDate to, List<DiscrepancyType> discrepancyTypes, Pageable pageable);

    /** Shifts in the date range that sold the given fuel, newest first. */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate BETWEEN :from AND :to
              AND EXISTS (SELECT 1 FROM ShiftFuelReading r WHERE r.shiftId = s.id AND r.fuelType = :fuelType)
            ORDER BY s.actualStartTime DESC
            """)
    Page<Shift> findHistoryForFuel(@Param("pumpId") Long pumpId,
                                   @Param("from") LocalDate from,
                                   @Param("to") LocalDate to,
                                   @Param("fuelType") FuelType fuelType,
                                   Pageable pageable);

    /** One operator's shifts in the date range that sold the given fuel, newest first. */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.operatorId = :operatorId
              AND s.shiftDate BETWEEN :from AND :to
              AND EXISTS (SELECT 1 FROM ShiftFuelReading r WHERE r.shiftId = s.id AND r.fuelType = :fuelType)
            ORDER BY s.actualStartTime DESC
            """)
    Page<Shift> findOperatorHistoryForFuel(@Param("pumpId") Long pumpId,
                                           @Param("operatorId") Long operatorId,
                                           @Param("from") LocalDate from,
                                           @Param("to") LocalDate to,
                                           @Param("fuelType") FuelType fuelType,
                                           Pageable pageable);

    // Operator-scoped history: an operator only sees their own shifts.
    Page<Shift> findByPumpIdAndOperatorIdOrderByActualStartTimeDesc(Long pumpId, Long operatorId, Pageable pageable);

    Page<Shift> findByPumpIdAndOperatorIdAndShiftDateBetweenOrderByActualStartTimeDesc(
            Long pumpId, Long operatorId, LocalDate from, LocalDate to, Pageable pageable);

    Page<Shift> findByPumpIdAndOperatorIdAndShiftDateBetweenAndDiscrepancyTypeInOrderByActualStartTimeDesc(
            Long pumpId, Long operatorId, LocalDate from, LocalDate to, List<DiscrepancyType> discrepancyTypes,
            Pageable pageable);

    // ── Operator deactivation guards (Business Rules 30, 45) ─────────────────

    /** True if operator has any open shift — blocks deactivation (Rule 45). */
    @Query("""
            SELECT COUNT(s) > 0 FROM Shift s
            WHERE s.operatorId = :operatorId
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    boolean hasOpenShift(Long operatorId);

    /** True if operator has any unresolved discrepancy, escalated ones included — blocks deactivation (Rule 30). */
    @Query("""
            SELECT COUNT(s) > 0 FROM Shift s
            WHERE s.operatorId = :operatorId
              AND s.status IN ('CLOSED_DISCREPANCY_PENDING', 'CLOSED_DISCREPANCY_PENDING_APPROVAL')
            """)
    boolean hasUnresolvedDiscrepancy(Long operatorId);

    /** Unresolved SHORT discrepancies of the pump, escalated ones included. */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.status IN ('CLOSED_DISCREPANCY_PENDING', 'CLOSED_DISCREPANCY_PENDING_APPROVAL')
              AND s.discrepancyType = 'SHORT'
            """)
    List<Shift> findUnresolvedShortagesByPumpId(@Param("pumpId") Long pumpId);

    /** True if operator has a discrepancy escalated for owner approval — blocks deactivation (Rule 30). */
    @Query("""
            SELECT COUNT(s) > 0 FROM Shift s
            WHERE s.operatorId = :operatorId
              AND s.status = 'CLOSED_DISCREPANCY_PENDING_APPROVAL'
            """)
    boolean hasDiscrepancyPendingApproval(Long operatorId);

    // ── Overdue shift auto-close job ──────────────────────────────────────────

    /** Ids of all OPEN or OPEN_OVERDUE shifts on pumps that are not suspended. Used by the auto-close scheduler. */
    @Query("""
            SELECT s.id FROM Shift s
            WHERE s.status IN ('OPEN', 'OPEN_OVERDUE')
              AND EXISTS (SELECT 1 FROM PumpLocation p WHERE p.id = s.pumpId AND p.enabled = true)
            ORDER BY s.actualStartTime ASC
            """)
    List<Long> findAllOpenShiftIds();

    // ── Report queries ────────────────────────────────────────────────────────

    /**
     * Closed shifts for a pump within a date range (inclusive), as the balance sheet counts them: an auto-closed shift
     * has no closing readings or collections yet, so it is left out. Used by P&L, shift and discrepancy reports.
     */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate BETWEEN :from AND :to
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY s.shiftDate ASC, s.actualStartTime ASC
            """)
    List<Shift> findClosedShiftsByDateRange(Long pumpId, LocalDate from, LocalDate to);

    /** Auto-closed shifts in the date range still waiting for their closing readings to be entered. */
    @Query("""
            SELECT COUNT(s) FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate BETWEEN :from AND :to
              AND s.status = 'AUTO_CLOSED_OVERDUE'
            """)
    long countAutoClosedShiftsByDateRange(Long pumpId, LocalDate from, LocalDate to);

    /** Moves the pump's pending discrepancies to or from owner approval for a changed escalation threshold. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE shifts
            SET status = CASE WHEN discrepancy_amount > :threshold
                                  THEN 'CLOSED_DISCREPANCY_PENDING_APPROVAL'::shift_status
                              ELSE 'CLOSED_DISCREPANCY_PENDING'::shift_status
                         END,
                updated_at = NOW()
            WHERE pump_id = :pumpId
              AND status IN ('CLOSED_DISCREPANCY_PENDING', 'CLOSED_DISCREPANCY_PENDING_APPROVAL')
              AND discrepancy_amount IS NOT NULL
            """, nativeQuery = true)
    int reEscalatePendingDiscrepancies(@Param("pumpId") Long pumpId, @Param("threshold") BigDecimal threshold);

    /**
     * All shifts (open and closed) for a pump within a date range.
     * Used by attendance tracking to include operators who have opened but not yet closed a shift.
     */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate BETWEEN :from AND :to
            ORDER BY s.shiftDate ASC, s.actualStartTime ASC
            """)
    List<Shift> findAllShiftsByDateRange(Long pumpId, LocalDate from, LocalDate to);

    /** Shifts for a specific operator on a pump within a date range. Used by operator duty report. */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.operatorId = :operatorId
              AND s.shiftDate BETWEEN :from AND :to
            ORDER BY s.shiftDate ASC, s.actualStartTime ASC
            """)
    List<Shift> findByPumpIdAndOperatorIdAndDateRange(Long pumpId, Long operatorId, LocalDate from, LocalDate to);

    /**
     * Returns an operator's shifts, of any date, whose SHORT discrepancy was resolved via SALARY_DEDUCTION and whose
     * deduction no payroll has taken yet (payroll_resolved_shifts), so a deduction chosen after the payroll of its
     * period was generated is taken by the next one.
     *
     * Native query required: Hibernate maps the JPQL enum literal to
     * 'SALARY_DEDUCTION'::DiscrepancyResolution (Java class name), but the PostgreSQL
     * type is discrepancy_resolution (snake_case), causing a type-not-found error.
     */
    @Query(value = """
            SELECT * FROM shifts
            WHERE pump_id = :pumpId
              AND operator_id = :operatorId
              AND discrepancy_resolution = 'SALARY_DEDUCTION'::discrepancy_resolution
              AND discrepancy_type = 'SHORT'::discrepancy_type
              AND discrepancy_amount IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM payroll_resolved_shifts prs WHERE prs.shift_id = shifts.id)
            ORDER BY shift_date ASC
            """, nativeQuery = true)
    List<Shift> findUntakenSalaryDeductionShifts(
            @Param("pumpId") Long pumpId,
            @Param("operatorId") Long operatorId);

    // ── Balance sheet queries ─────────────────────────────────────────────────

    /**
     * Closed shifts for a specific shift definition on a given business date.
     * Used when generating a SHIFT balance sheet.
     * Excludes any shift still in an open/active state.
     */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate = :shiftDate
              AND s.shiftDefinitionId = :shiftDefinitionId
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY s.actualEndTime ASC
            """)
    List<Shift> findClosedShiftsByDefinition(Long pumpId, LocalDate shiftDate, Long shiftDefinitionId);

    /**
     * All closed shifts for a full calendar date.
     * Used for historical DAY balance sheets where reportDate is in the past.
     */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate = :shiftDate
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY s.actualEndTime ASC
            """)
    List<Shift> findClosedShiftsByDate(Long pumpId, LocalDate shiftDate);

    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate = :shiftDate
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY s.actualStartTime ASC
            """)
    List<Shift> findOpenShiftsByDate(Long pumpId, LocalDate shiftDate);

    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate = :shiftDate
              AND s.shiftDefinitionId = :shiftDefinitionId
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            ORDER BY s.actualStartTime ASC
            """)
    List<Shift> findOpenShiftsByDefinition(Long pumpId, LocalDate shiftDate, Long shiftDefinitionId);

    /**
     * Shifts that ended (closed by an operator or auto-closed by the overdue job) within (from, to].
     * Used by alert generation, which must see night shifts whose shift date is the previous day.
     */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.actualEndTime > :from
              AND s.actualEndTime <= :to
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE')
            ORDER BY s.actualEndTime ASC
            """)
    List<Shift> findShiftsEndedBetween(@Param("pumpId") Long pumpId,
                                       @Param("from") OffsetDateTime from,
                                       @Param("to") OffsetDateTime to);

    // ── Settlement wallet queries ─────────────────────────────────────────────

    /**
     * Total UPI collected across ALL closed shifts for a pump.
     * Used by the settlement wallet to compute pending balance: collected − settled.
     * COALESCE guarantees non-null even when no shifts exist yet.
     */
    @Query("""
            SELECT COALESCE(SUM(s.upiCollected), 0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    BigDecimal sumUpiCollectedByPumpId(@Param("pumpId") Long pumpId);

    @Query("""
            SELECT COALESCE(SUM(s.cardCollected), 0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    BigDecimal sumCardCollectedByPumpId(@Param("pumpId") Long pumpId);

    @Query("""
            SELECT COALESCE(SUM(s.fleetCardCollected), 0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    BigDecimal sumFleetCardCollectedByPumpId(@Param("pumpId") Long pumpId);

    /**
     * Total UPI collected across ALL closed shifts for a pump on or before a given date.
     * Used for the historical wallet snapshot on balance sheets.
     */
    @Query("""
            SELECT COALESCE(SUM(s.upiCollected), 0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate <= :asOf
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    BigDecimal sumUpiCollectedByPumpIdAsOf(@Param("pumpId") Long pumpId, @Param("asOf") LocalDate asOf);

    @Query("""
            SELECT COALESCE(SUM(s.cardCollected), 0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate <= :asOf
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    BigDecimal sumCardCollectedByPumpIdAsOf(@Param("pumpId") Long pumpId, @Param("asOf") LocalDate asOf);

    @Query("""
            SELECT COALESCE(SUM(s.fleetCardCollected), 0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate <= :asOf
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            """)
    BigDecimal sumFleetCardCollectedByPumpIdAsOf(@Param("pumpId") Long pumpId, @Param("asOf") LocalDate asOf);

    /**
     * Per-date breakdown of closed-shift collections for the given pump and date range.
     * Returns one row per shift date: [shiftDate, sumUpi, sumCard, sumFleetCard].
     * Used by the payment settlement daily-summary endpoint.
     */
    @Query("""
            SELECT s.shiftDate,
                   COALESCE(SUM(s.upiCollected),        0),
                   COALESCE(SUM(s.cardCollected),       0),
                   COALESCE(SUM(s.fleetCardCollected),  0)
            FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.shiftDate BETWEEN :from AND :to
              AND s.status NOT IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            GROUP BY s.shiftDate
            ORDER BY s.shiftDate ASC
            """)
    List<Object[]> collectionsGroupedByDate(@Param("pumpId") Long pumpId,
                                            @Param("from") LocalDate from,
                                            @Param("to") LocalDate to);

    /**
     * Returns true if any shift (in any status) references one of the given shift definition IDs.
     * Used before deleting a shift definition group to enforce referential safety at the application layer.
     */
    @Query("""
            SELECT COUNT(s) > 0 FROM Shift s
            WHERE s.shiftDefinitionId IN :definitionIds
            """)
    boolean existsByShiftDefinitionIdIn(@Param("definitionIds") List<Long> definitionIds);

    /**
     * All shifts for a user on a pump that still have an unresolved SHORT discrepancy (OVER cannot be deducted).
     * Used by the payroll generation flow to present the owner with pending discrepancies
     * and offer to resolve them as SALARY_DEDUCTION in the current payroll run.
     */
    @Query("""
            SELECT s FROM Shift s
            WHERE s.pumpId = :pumpId
              AND s.operatorId = :operatorId
              AND s.status IN ('CLOSED_DISCREPANCY_PENDING', 'CLOSED_DISCREPANCY_PENDING_APPROVAL')
              AND s.discrepancyType = 'SHORT'
            ORDER BY s.shiftDate DESC
            """)
    List<Shift> findPendingDiscrepanciesByPumpAndOperator(
            @Param("pumpId") Long pumpId, @Param("operatorId") Long operatorId);

    /**
     * Total cash recovered from operators for SHORT discrepancies on a given IST calendar date, part recoveries included.
     * Used by DAY balance sheets to show inbound cash from operator repayments on the day it was received.
     */
    @Query(value = """
            SELECT COALESCE(SUM(cash_recovery_amount), 0)
            FROM shifts
            WHERE pump_id = :pumpId
              AND cash_recovery_amount IS NOT NULL
              AND cash_recovered_at >= CAST(:date AS timestamp) AT TIME ZONE 'Asia/Kolkata'
              AND cash_recovered_at < (CAST(:date AS timestamp) + INTERVAL '1 day') AT TIME ZONE 'Asia/Kolkata'
            """, nativeQuery = true)
    BigDecimal sumCashRecoveriesOnDate(@Param("pumpId") Long pumpId, @Param("date") LocalDate date);

    /**
     * Counts shifts for the given nozzle, business date, and shift definition.
     * Used during backfill to enforce the one-shift-per-nozzle-per-window-per-day constraint.
     *
     * Native SQL is used here because JPQL cannot combine an unrelated-entity JOIN (ShiftNozzle
     * has no mapped association to Shift) with a COUNT aggregate in the SELECT clause — Hibernate
     * fails to parse that combination at EntityManagerFactory initialisation time.
     */
    @Query(value = """
            SELECT COUNT(*) FROM shifts s
            JOIN shift_nozzles sn ON sn.shift_id = s.id
            WHERE sn.nozzle_id = :nozzleId
              AND s.shift_date = :shiftDate
              AND s.shift_definition_id = :shiftDefinitionId
            """, nativeQuery = true)
    Long countForNozzleDateAndDefinition(
            @Param("nozzleId") Long nozzleId,
            @Param("shiftDate") LocalDate shiftDate,
            @Param("shiftDefinitionId") Long shiftDefinitionId);

    boolean existsByPumpId(Long pumpId);

    // ── Multi-pump overview ───────────────────────────────────────────────────

    /** One row per pump: [pumpId, SUM(totalAmountDue)] for shifts dated {@code shiftDate} that have an amount due. */
    @Query("""
            SELECT s.pumpId, SUM(s.totalAmountDue)
            FROM Shift s
            WHERE s.pumpId IN :pumpIds
              AND s.shiftDate = :shiftDate
              AND s.totalAmountDue IS NOT NULL
            GROUP BY s.pumpId
            """)
    List<Object[]> sumAmountDueByPumpForDate(@Param("pumpIds") Collection<Long> pumpIds,
                                             @Param("shiftDate") LocalDate shiftDate);

    /** One row per pump and status: [pumpId, status, count] for shifts that are still open. */
    @Query("""
            SELECT s.pumpId, s.status, COUNT(s)
            FROM Shift s
            WHERE s.pumpId IN :pumpIds
              AND s.status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE')
            GROUP BY s.pumpId, s.status
            """)
    List<Object[]> countOpenShiftsByPumpAndStatus(@Param("pumpIds") Collection<Long> pumpIds);
}
