package com.ppms.user;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByPhoneNumber(String phoneNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    boolean existsByPhoneNumber(String phoneNumber);

    boolean existsByPhoneNumberAndIdNot(String phoneNumber, Long id);

    boolean existsByEmployeeId(String employeeId);

    List<User> findByPhoneNumberIn(Collection<String> phoneNumbers);

    List<User> findByEmployeeIdIn(Collection<String> employeeIds);

    List<User> findByAssignedPumpIdAndRoleAndStatus(Long pumpId, UserRole role, UserStatus status);

    List<User> findByAssignedPumpIdAndStatus(Long pumpId, UserStatus status);

    /** All staff at a pump regardless of status — used by Setup page to show active + inactive. */
    List<User> findByAssignedPumpId(Long pumpId);

    /** Count of users assigned to a pump — used to generate sequential employee IDs (EMP{pumpId}{seq}). */
    long countByAssignedPumpId(Long pumpId);

    /** All users with a given role — used by SUPER_ADMIN to list all pump owners. */
    List<User> findByRole(UserRole role);

    /** Count of users with a given role — used by SUPER_ADMIN analytics. */
    long countByRole(UserRole role);

    /** Staff with one of the roles who work at a real pump; demo pump staff are sample data. */
    @Query("SELECT COUNT(u) FROM User u WHERE u.role IN :roles AND NOT EXISTS "
            + "(SELECT p.id FROM PumpLocation p WHERE p.id = u.assignedPumpId AND p.demo = true)")
    long countByRoleInOutsideDemoPumps(@Param("roles") Collection<UserRole> roles);

    /** Batch staff count per pump — returns [pumpId, count] pairs. Avoids N+1 when building owner summary. */
    @Query("SELECT u.assignedPumpId, COUNT(u) FROM User u WHERE u.assignedPumpId IN :pumpIds GROUP BY u.assignedPumpId")
    List<Object[]> countStaffByPumpIds(@Param("pumpIds") List<Long> pumpIds);

    /** Users assigned to the pump, and users who worked a shift there between the dates, their own or someone else's. */
    @Query("""
            SELECT u FROM User u
            WHERE u.assignedPumpId = :pumpId
               OR EXISTS (SELECT s.id FROM Shift s
                          WHERE s.pumpId = :pumpId AND s.operatorId = u.id AND s.shiftDate BETWEEN :from AND :to)
               OR EXISTS (SELECT so.id FROM ShiftOperator so, Shift s
                          WHERE so.shiftId = s.id AND s.pumpId = :pumpId AND so.operatorId = u.id
                            AND s.shiftDate BETWEEN :from AND :to)
            ORDER BY u.fullName
            """)
    List<User> findAssignedToOrWorkedAtPumpBetween(@Param("pumpId") Long pumpId, @Param("from") LocalDate from,
                                                   @Param("to") LocalDate to);

    boolean existsByAssignedPumpId(Long assignedPumpId);

    boolean existsByAssignedPumpIdAndStatus(Long assignedPumpId, UserStatus status);
}
