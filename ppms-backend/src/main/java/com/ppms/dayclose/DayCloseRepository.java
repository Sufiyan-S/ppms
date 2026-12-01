package com.ppms.dayclose;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DayCloseRepository extends JpaRepository<DayClose, Long> {

    Optional<DayClose> findByPumpIdAndBusinessDate(Long pumpId, LocalDate businessDate);

    List<DayClose> findByPumpIdAndBusinessDateBetween(Long pumpId, LocalDate from, LocalDate to);

    @Query("""
            SELECT d.businessDate FROM DayClose d
            WHERE d.pumpId = :pumpId AND d.businessDate IN :dates AND d.status IN :statuses
            ORDER BY d.businessDate
            """)
    List<LocalDate> findDatesWithStatus(@Param("pumpId") Long pumpId, @Param("dates") Collection<LocalDate> dates,
                                        @Param("statuses") Collection<DayCloseStatus> statuses);

    Page<DayClose> findByPumpIdOrderByBusinessDateDesc(Long pumpId, Pageable pageable);

    Page<DayClose> findByPumpIdAndStatusOrderByBusinessDateDesc(Long pumpId, DayCloseStatus status, Pageable pageable);

    long countByPumpIdAndStatus(Long pumpId, DayCloseStatus status);

    /** Held by every write dated on the day until its transaction ends; writes share it, a close waits for them. */
    @Query(value = "SELECT COUNT(*) FROM pg_advisory_xact_lock_shared(CAST(:pumpId AS int), CAST(:epochDay AS int))",
            nativeQuery = true)
    long lockDayForWriting(@Param("pumpId") Long pumpId, @Param("epochDay") long epochDay);

    /** Held by a close, approval or re-open of the day until its transaction ends; waits for writes in progress. */
    @Query(value = "SELECT COUNT(*) FROM pg_advisory_xact_lock(CAST(:pumpId AS int), CAST(:epochDay AS int))",
            nativeQuery = true)
    long lockDayForClosing(@Param("pumpId") Long pumpId, @Param("epochDay") long epochDay);

    @Modifying
    @Query("UPDATE DayClose d SET d.balanceSheetId = :sheetId WHERE d.pumpId = :pumpId AND d.businessDate = :date")
    int linkBalanceSheet(@Param("pumpId") Long pumpId, @Param("date") LocalDate date, @Param("sheetId") Long sheetId);
}
