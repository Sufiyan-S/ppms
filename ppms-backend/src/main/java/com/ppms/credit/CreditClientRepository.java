package com.ppms.credit;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CreditClientRepository extends JpaRepository<CreditClient, Long> {

    boolean existsByIdAndPumpId(Long id, Long pumpId);

    List<CreditClient> findByPumpIdOrderByNameAsc(Long pumpId);

    boolean existsByPumpIdAndName(Long pumpId, String name);

    // Root-client uniqueness check: name must be unique per pump among root accounts only
    boolean existsByPumpIdAndNameIgnoreCaseAndParentClientIdIsNull(Long pumpId, String name);

    // Sub-account uniqueness check: name must be unique per parent
    boolean existsByParentClientIdAndNameIgnoreCase(Long parentClientId, String name);

    // Resolves a credit entry given by name only; sub-account names repeat across groups, so only main accounts match
    List<CreditClient> findByPumpIdAndNameAndParentClientIdIsNull(Long pumpId, String name);

    /**
     * Fetches a client with a PESSIMISTIC WRITE lock (SELECT FOR UPDATE).
     *
     * Used exclusively in the credit limit enforcement path (validateCreditSaleAllowed).
     * Two operators at the same pump can simultaneously add credit entries for the same
     * fleet client. Without a row-level lock, both could read the same outstanding balance,
     * both pass the limit check, and together exceed the limit with no error.
     *
     * The lock serialises concurrent credit sales for the same limit-holder so only one
     * transaction can read-and-check at a time. The calling method (validateCreditSaleAllowed)
     * runs within a @Transactional boundary — the lock is held until that transaction commits.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CreditClient c WHERE c.id = :id")
    Optional<CreditClient> findByIdForUpdate(@Param("id") Long id);

    // Used by InterestStagingJob to fetch only clients matching a given interest billing period
    List<CreditClient> findByInterestPeriod(InterestPeriod interestPeriod);

    // Sub-account queries — used to enforce hierarchy and compute parent-level outstanding
    List<CreditClient> findByParentClientId(Long parentClientId);

    // Batch version — fetches all sub-accounts for multiple parents in one query
    List<CreditClient> findByParentClientIdIn(java.util.Collection<Long> parentClientIds);

    // Returns only root (parent/standalone) accounts for a pump — excludes sub-accounts
    List<CreditClient> findByPumpIdAndParentClientIdIsNullOrderByNameAsc(Long pumpId);


    /** An inactive client may still look up what it owes and pay it; a closed or merged one may not. */
    List<CreditClient> findAllByPumpIdAndPhoneAndClosedAtIsNull(Long pumpId, String phone);

    /**
     * Deposits, adjustments, disputes, vehicles, promises, reminders, statements, invoices, blocked-credit exceptions,
     * payment reversals, GST credit notes or clients merged into it: any of these keeps the client from being deleted.
     */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM credit_deposits WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_adjustments WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_disputes WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM client_vehicles WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_payment_promises WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_reminders WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_monthly_statements WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_invoices WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_close_exceptions WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_payment_reversals WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM gst_credit_notes WHERE client_id = :clientId)
                OR EXISTS (SELECT 1 FROM credit_clients WHERE merged_into_client_id = :clientId)
            """, nativeQuery = true)
    boolean hasDeskOrCollectionRecords(@Param("clientId") Long clientId);

    // Pump-wide phone lookup — used for root client creation (no group yet, any match is a conflict)
    boolean existsByPumpIdAndPhone(Long pumpId, String phone);

    // Group-aware phone conflict check for sub-account create/update.
    // A conflict exists if any client in the pump has this phone AND is NOT in the same group
    // (group = the parent itself + all its direct sub-accounts).
    @Query("SELECT COUNT(c) > 0 FROM CreditClient c WHERE c.pumpId = :pumpId AND c.phone = :phone AND c.id <> :parentId AND (c.parentClientId IS NULL OR c.parentClientId <> :parentId)")
    boolean existsPhoneConflictForSubAccount(@Param("pumpId") Long pumpId, @Param("phone") String phone, @Param("parentId") Long parentId);

    // Group-aware phone conflict check for root client update.
    // A conflict exists if any client in the pump has this phone AND is NOT in the root client's own group
    // (group = the root client itself + all its direct sub-accounts).
    @Query("SELECT COUNT(c) > 0 FROM CreditClient c WHERE c.pumpId = :pumpId AND c.phone = :phone AND c.id <> :clientId AND (c.parentClientId IS NULL OR c.parentClientId <> :clientId)")
    boolean existsPhoneConflictForRootClientUpdate(@Param("pumpId") Long pumpId, @Param("phone") String phone, @Param("clientId") Long clientId);

    boolean existsByPumpId(Long pumpId);
}
