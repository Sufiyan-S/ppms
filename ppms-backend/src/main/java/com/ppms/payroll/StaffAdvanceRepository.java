package com.ppms.payroll;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface StaffAdvanceRepository extends JpaRepository<StaffAdvance, Long> {

    Optional<StaffAdvance> findByIdAndPumpId(Long id, Long pumpId);

    List<StaffAdvance> findByPumpIdOrderByAdvanceDateDescIdDesc(Long pumpId);

    List<StaffAdvance> findByPumpIdAndStaffUserIdOrderByAdvanceDateDescIdDesc(Long pumpId, Long staffUserId);

    /** The staff member's active advances, oldest first, the order payroll recovers them in. */
    List<StaffAdvance> findByPumpIdAndStaffUserIdAndStatusOrderByAdvanceDateAscIdAsc(Long pumpId, Long staffUserId,
                                                                                     StaffAdvanceStatus status);

    /** What the staff member still owes on active advances at every pump: given less already recovered by payroll. */
    @Query("""
            SELECT COALESCE(SUM(a.amount), 0) - COALESCE((SELECT SUM(r.amount) FROM StaffAdvanceRecovery r, StaffAdvance b
                   WHERE r.advanceId = b.id AND b.staffUserId = :staffUserId
                     AND b.status = com.ppms.payroll.StaffAdvanceStatus.ACTIVE), 0)
            FROM StaffAdvance a
            WHERE a.staffUserId = :staffUserId AND a.status = com.ppms.payroll.StaffAdvanceStatus.ACTIVE
            """)
    BigDecimal outstandingOfStaff(@Param("staffUserId") Long staffUserId);
}
