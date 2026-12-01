package com.ppms.cash;

import com.ppms.audit.AuditAction;
import com.ppms.audit.AuditService;
import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.common.time.BusinessClock;
import com.ppms.dayclose.ClosedDayGuard;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Movements of the pump's safe. People record them by hand with a note; a mistaken one is never edited but cancelled
 * by a reversal entry dated on the same day, so the ledger keeps both and the audit log says who did it and why.
 * Every write locks the pump row, so the balance check, the one-opening-balance rule and reversals cannot race.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CashDrawerService {

    private static final String ENTITY_NAME = "CashEvent";
    private static final Set<CashEventType> REVERSIBLE_TYPES =
            EnumSet.of(CashEventType.OPENING_BALANCE, CashEventType.CASH_IN, CashEventType.CASH_OUT);

    private final CashEventRepository cashEventRepository;
    private final ClosedDayGuard closedDayGuard;
    private final PumpLocationRepository pumpLocationRepository;
    private final AuditService auditService;
    private final BusinessClock businessClock;

    @Transactional
    public CashEvent recordCashEvent(Long pumpId, RecordCashEventRequest req, User currentUser) {
        CashEventType type = req.getEventType();
        if (!type.isRecordedByHand()) {
            throw new BusinessException(ErrorCodes.CASH_EVENT_TYPE_NOT_MANUAL,
                    Map.of("eventTypeCode", type.name()),
                    type + " movements cannot be typed in by hand: drops are confirmed, deposits recorded with their slip,"
                            + " and the closing balance is worked out from the movements.");
        }
        if (type == CashEventType.OPENING_BALANCE && !isOwnerOrAdmin(currentUser)) {
            throw new BusinessException(ErrorCodes.CASH_OPENING_BALANCE_OWNER_ONLY, Map.of(),
                    "Only an owner or admin can record the safe's opening balance.");
        }
        lockPump(pumpId);
        closedDayGuard.requireOpen(pumpId, req.getEventDate());
        BigDecimal amount = req.getAmount().setScale(2, RoundingMode.HALF_UP);

        if (type == CashEventType.OPENING_BALANCE
                && cashEventRepository.existsByPumpIdAndEventTypeAndReversedAtIsNull(pumpId, CashEventType.OPENING_BALANCE)) {
            throw new BusinessException(ErrorCodes.CASH_OPENING_BALANCE_EXISTS, Map.of(),
                    "The safe already has an opening balance. Reverse it first if it was wrong.");
        }
        if (type == CashEventType.CASH_OUT) {
            requireSafeCovers(pumpId, req.getEventDate(), amount);
        }

        CashEvent event = cashEventRepository.save(CashEvent.builder()
                .pumpId(pumpId)
                .eventType(type)
                .amount(amount)
                .description(req.getDescription().trim())
                .eventDate(req.getEventDate())
                .recordedByUserId(currentUser.getId())
                .recordedByHand(true)
                .build());
        auditService.log(pumpId, AuditAction.CASH_EVENT_RECORDED, ENTITY_NAME, event.getId().toString(),
                type + " of ₹" + amount + " on " + event.getEventDate() + ": " + event.getDescription(), currentUser);
        log.info("Cash event recorded: pump={}, event={}, type={}, amount={}, date={}, by={}",
                pumpId, event.getId(), type, amount, event.getEventDate(), currentUser.getId());
        return event;
    }

    /**
     * Cancels a movement typed by hand with an opposite entry on the same day. Taking back a cash-in must leave the
     * safe covered on that day and every later one; reversing a cash-out or a wrong opening balance is not checked,
     * as it corrects money that never really left or was never really there.
     */
    @Transactional
    public CashEvent reverseCashEvent(Long pumpId, Long eventId, String reason, User currentUser) {
        lockPump(pumpId);
        CashEvent original = cashEventRepository.findById(eventId)
                .filter(found -> found.getPumpId().equals(pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.CASH_EVENT, "Cash event not found"));
        if (!original.isRecordedByHand() || original.getReversesEventId() != null
                || !REVERSIBLE_TYPES.contains(original.getEventType())) {
            throw new BusinessException(ErrorCodes.CASH_EVENT_NOT_REVERSIBLE,
                    Map.of("eventTypeCode", original.getEventType().name()),
                    "Only an opening balance, cash in or cash out typed by hand can be reversed.");
        }
        if (original.getReversedAt() != null) {
            throw new BusinessException(ErrorCodes.CASH_EVENT_ALREADY_REVERSED, Map.of(),
                    "This cash movement is already reversed.");
        }
        closedDayGuard.requireOpen(pumpId, original.getEventDate());
        requireCashInReversalCovered(original);
        CashEvent reversal = saveReversal(original, reason.trim(), currentUser);
        auditService.log(pumpId, AuditAction.CASH_EVENT_REVERSED, ENTITY_NAME, original.getId().toString(),
                "Reversed " + original.getEventType() + " of ₹" + original.getAmount() + " on " + original.getEventDate()
                        + " (reversal #" + reversal.getId() + "): " + reversal.getDescription(), currentUser);
        log.info("Cash event reversed: pump={}, event={}, reversal={}, by={}",
                pumpId, original.getId(), reversal.getId(), currentUser.getId());
        return reversal;
    }

    /** Puts money into the safe for another record (a security deposit taken in cash); the caller audits that record. */
    @Transactional
    public CashEvent recordAutomaticCashIn(Long pumpId, BigDecimal amount, LocalDate eventDate, String description,
                                           User currentUser) {
        lockPump(pumpId);
        return cashEventRepository.save(CashEvent.builder()
                .pumpId(pumpId)
                .eventType(CashEventType.CASH_IN)
                .amount(amount.setScale(2, RoundingMode.HALF_UP))
                .description(description)
                .eventDate(eventDate)
                .recordedByUserId(currentUser.getId())
                .build());
    }

    /** Pays money out of the safe for another record (a supplier payment); the caller audits that record. */
    @Transactional
    public CashEvent recordAutomaticCashOut(Long pumpId, BigDecimal amount, LocalDate eventDate, String description,
                                            User currentUser) {
        lockPump(pumpId);
        requireSafeCovers(pumpId, eventDate, amount.setScale(2, RoundingMode.HALF_UP));
        return cashEventRepository.save(CashEvent.builder()
                .pumpId(pumpId)
                .eventType(CashEventType.CASH_OUT)
                .amount(amount.setScale(2, RoundingMode.HALF_UP))
                .description(description)
                .eventDate(eventDate)
                .recordedByUserId(currentUser.getId())
                .build());
    }

    /** Cancels an automatic movement when the record that made it is voided; the caller audits the void. */
    @Transactional
    public CashEvent reverseAutomaticEvent(Long pumpId, Long eventId, String reason, User currentUser) {
        lockPump(pumpId);
        CashEvent original = cashEventRepository.findById(eventId)
                .filter(found -> found.getPumpId().equals(pumpId))
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.CASH_EVENT, "Cash event not found"));
        if (original.getReversedAt() != null) {
            throw new BusinessException(ErrorCodes.CASH_EVENT_ALREADY_REVERSED, Map.of(),
                    "This cash movement is already reversed.");
        }
        requireCashInReversalCovered(original);
        return saveReversal(original, reason, currentUser);
    }

    private CashEvent saveReversal(CashEvent original, String reason, User currentUser) {
        original.setReversedAt(businessClock.now());
        cashEventRepository.save(original);
        return cashEventRepository.save(CashEvent.builder()
                .pumpId(original.getPumpId())
                .eventType(original.getEventType() == CashEventType.CASH_OUT ? CashEventType.CASH_IN : CashEventType.CASH_OUT)
                .amount(original.getAmount())
                .description("Reversal of " + original.getEventType() + " #" + original.getId() + ": " + reason)
                .eventDate(original.getEventDate())
                .recordedByUserId(currentUser.getId())
                .reversesEventId(original.getId())
                .build());
    }

    private void requireCashInReversalCovered(CashEvent original) {
        if (original.getEventType() == CashEventType.CASH_IN) {
            requireSafeCovers(original.getPumpId(), original.getEventDate(), original.getAmount());
        }
    }

    /**
     * Money taken out of the safe on a day must be in it at the end of that day, and taking it out must not leave any
     * later day ending below zero, so a back-dated outflow cannot spend cash that only arrived afterwards. The caller
     * holds the pump row lock.
     */
    public void requireSafeCovers(Long pumpId, LocalDate date, BigDecimal amount) {
        BigDecimal balanceThatDay = cashEventRepository.computeBalanceAtEndOf(pumpId, date).setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(balanceThatDay) > 0) {
            throw new BusinessException(ErrorCodes.CASH_OUT_EXCEEDS_BALANCE,
                    Map.of("amount", amount.toPlainString(), "balance", balanceThatDay.toPlainString(), "date", date.toString()),
                    "Cash-out amount ₹" + amount + " exceeds the ₹" + balanceThatDay + " the safe held at the end of "
                            + date + ".");
        }
        BigDecimal lowestLater = cashEventRepository.findLowestEndOfDayBalanceFrom(pumpId, date);
        if (lowestLater != null && amount.compareTo(lowestLater) > 0) {
            BigDecimal lowest = lowestLater.setScale(2, RoundingMode.HALF_UP);
            throw new BusinessException(ErrorCodes.CASH_OUT_LEAVES_SAFE_NEGATIVE,
                    Map.of("amount", amount.toPlainString(), "lowestBalance", lowest.toPlainString(), "date", date.toString()),
                    "Taking ₹" + amount + " out of the safe on " + date + " would leave it below zero on a later day, "
                            + "when it held only ₹" + lowest + ".");
        }
    }

    /**
     * Locks the pump row for a caller that moves safe cash for its own record. It must come before the closed-day
     * check, in the same order as Day Close, or the two can deadlock.
     */
    public void lockPump(Long pumpId) {
        pumpLocationRepository.findByIdForUpdate(pumpId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.PUMP, "Pump not found: " + pumpId));
    }

    private static boolean isOwnerOrAdmin(User user) {
        return user.getRole() == UserRole.OWNER || user.getRole() == UserRole.ADMIN || user.getRole() == UserRole.SUPER_ADMIN;
    }
}
