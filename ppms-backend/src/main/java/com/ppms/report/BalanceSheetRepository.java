package com.ppms.report;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public interface BalanceSheetRepository extends JpaRepository<BalanceSheet, Long> {

    /** All reports for a pump, newest first — used for history list */
    List<BalanceSheet> findByPumpIdOrderByReportDateDescGeneratedAtDesc(Long pumpId);

    /** All reports for a pump, paginated — used for history list with pagination */
    Page<BalanceSheet> findByPumpIdOrderByReportDateDescGeneratedAtDesc(Long pumpId, Pageable pageable);

    /** Reports within a date range */
    List<BalanceSheet> findByPumpIdAndReportDateBetweenOrderByReportDateDescGeneratedAtDesc(
            Long pumpId, LocalDate from, LocalDate to);

    /** Reports within a date range, paginated */
    Page<BalanceSheet> findByPumpIdAndReportDateBetweenOrderByReportDateDescGeneratedAtDesc(
            Long pumpId, LocalDate from, LocalDate to, Pageable pageable);

    /** Check if a SHIFT report already exists for this pump / date / shift definition */
    Optional<BalanceSheet> findFirstByPumpIdAndReportDateAndShiftDefinitionId(
            Long pumpId, LocalDate reportDate, Long shiftDefinitionId);

    /** Check if a DAY report already exists */
    Optional<BalanceSheet> findFirstByPumpIdAndReportDateAndReportType(
            Long pumpId, LocalDate reportDate, BalanceSheetReportType reportType);

    Optional<BalanceSheet> findFirstByPumpIdAndReportDateAndReportTypeOrderByGeneratedAtDesc(
            Long pumpId, LocalDate reportDate, BalanceSheetReportType reportType);

    /** Count of SHIFT reports for this definition — used to compute revision numbers */
    long countByPumpIdAndReportDateAndShiftDefinitionId(Long pumpId, LocalDate reportDate, Long shiftDefinitionId);

    List<BalanceSheet> findByPumpIdAndReportDateAndReportTypeAndStaleTrue(Long pumpId, LocalDate reportDate,
                                                                         BalanceSheetReportType reportType);

    /** Count of DAY reports for this period — used to compute revision numbers */
    long countByPumpIdAndReportDateAndReportType(Long pumpId, LocalDate reportDate, BalanceSheetReportType reportType);

    /** Marks every sheet of the pump on the given dates; a sheet already stale keeps its first reason. */
    @Modifying
    @Query("""
            UPDATE BalanceSheet b SET b.stale = true, b.staleReason = :reason, b.staleReasonCode = :reasonCode,
                   b.staleReasonParams = :reasonParams
            WHERE b.pumpId = :pumpId AND b.reportDate IN :dates AND b.stale = false
            """)
    int markStaleOnDates(@Param("pumpId") Long pumpId,
                         @Param("dates") Collection<LocalDate> dates,
                         @Param("reason") String reason,
                         @Param("reasonCode") String reasonCode,
                         @Param("reasonParams") Map<String, Object> reasonParams);

    /** Marks the DAY sheets of the dates and, when a definition is given, that definition's SHIFT sheets. */
    @Modifying
    @Query("""
            UPDATE BalanceSheet b SET b.stale = true, b.staleReason = :reason, b.staleReasonCode = :reasonCode,
                   b.staleReasonParams = :reasonParams
            WHERE b.pumpId = :pumpId AND b.reportDate IN :dates AND b.stale = false
              AND (b.shiftDefinitionId IS NULL OR b.shiftDefinitionId = :shiftDefinitionId)
            """)
    int markDayAndShiftSheetsStale(@Param("pumpId") Long pumpId,
                                   @Param("dates") Collection<LocalDate> dates,
                                   @Param("shiftDefinitionId") Long shiftDefinitionId,
                                   @Param("reason") String reason,
                                   @Param("reasonCode") String reasonCode,
                                   @Param("reasonParams") Map<String, Object> reasonParams);
}
