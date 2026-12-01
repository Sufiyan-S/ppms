package com.ppms.collection;

import com.ppms.common.exception.EntityType;
import com.ppms.common.exception.ResourceNotFoundException;
import com.ppms.credit.CreditClient;
import com.ppms.credit.CreditClientRepository;
import com.ppms.credit.CreditLedgerQueryService;
import com.ppms.credit.CreditStatement;
import com.ppms.credit.CreditStatementRenderer;
import com.ppms.pump.PumpLocation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.Optional;

/** Writes one client's statement for one month in its own transaction, so one failure does not undo the others. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonthlyStatementWriter {

    private final CreditMonthlyStatementRepository statementRepository;
    private final CreditClientRepository clientRepository;
    private final CreditLedgerQueryService ledgerQueryService;
    private final CreditStatementRenderer statementRenderer;

    /**
     * True when it stored a new statement or rewrote a stored one whose month changed since, such as a sale or payment
     * dated in that month entered later. False when the stored statement still matches, the account is closed, or the
     * client owes nothing at the end of the month and either had nothing in the month or is inactive. The pay link asks
     * for the balance at the end of the month.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean writeInNewTransaction(PumpLocation pump, Long clientId, YearMonth month) {
        LocalDate periodFrom = month.atDay(1);
        LocalDate periodTo = month.atEndOfMonth();
        CreditClient client = clientRepository.findById(clientId)
                .orElseThrow(() -> new ResourceNotFoundException(EntityType.CREDIT_CLIENT,
                        "Credit client not found: " + clientId));
        if (client.isClosed()) {
            return false;
        }
        CreditStatement statement = ledgerQueryService.getPeriodStatement(client, periodFrom, periodTo);
        Optional<CreditMonthlyStatement> stored = statementRepository.findByClientIdAndPeriodFrom(clientId, periodFrom);
        if (stored.isPresent()) {
            return rewriteIfChanged(stored.get(), pump, client, statement);
        }
        boolean closesAtZero = statement.outstanding().signum() == 0;
        if (closesAtZero && (statement.transactions().isEmpty() || !client.isActive())) {
            return false;
        }
        String html = render(pump, client, statement, periodFrom, periodTo);
        statementRepository.save(CreditMonthlyStatement.builder()
                .pumpId(pump.getId())
                .clientId(clientId)
                .periodFrom(periodFrom)
                .periodTo(periodTo)
                .closingBalance(statement.outstanding())
                .transactionCount(statement.transactions().size())
                .html(html)
                .build());
        return true;
    }

    private boolean rewriteIfChanged(CreditMonthlyStatement stored, PumpLocation pump, CreditClient client,
                                     CreditStatement statement) {
        boolean unchanged = stored.getClosingBalance().compareTo(statement.outstanding()) == 0
                && stored.getTransactionCount() == statement.transactions().size();
        if (unchanged) {
            return false;
        }
        log.info("Monthly statement rewritten: client={}, month={}, balance {} -> {}, transactions {} -> {}",
                client.getId(), stored.getPeriodFrom(), stored.getClosingBalance(), statement.outstanding(),
                stored.getTransactionCount(), statement.transactions().size());
        stored.setClosingBalance(statement.outstanding());
        stored.setTransactionCount(statement.transactions().size());
        stored.setHtml(render(pump, client, statement, stored.getPeriodFrom(), stored.getPeriodTo()));
        stored.setGeneratedAt(OffsetDateTime.now());
        statementRepository.save(stored);
        return true;
    }

    private String render(PumpLocation pump, CreditClient client, CreditStatement statement, LocalDate periodFrom,
                          LocalDate periodTo) {
        return statementRenderer.render(pump, client, statement, periodFrom, periodTo,
                UpiPaymentLink.forPump(pump, statement.outstanding(), client.getName()));
    }
}
