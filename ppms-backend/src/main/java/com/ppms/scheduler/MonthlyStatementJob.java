package com.ppms.scheduler;

import com.ppms.collection.MonthlyStatementService;
import com.ppms.common.time.BusinessClock;
import com.ppms.pump.PumpLocationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.YearMonth;
import java.util.List;

/**
 * Every day at noon stores each account's statement for the month just ended: on the 1st, after the last night shift of
 * the month has closed and the monthly interest has run, it writes them; later in the month it rewrites any whose month
 * changed since, as when a sale or payment dated in it is entered late. Each statement has its own transaction.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MonthlyStatementJob {

    private final MonthlyStatementService statementService;
    private final PumpLocationRepository pumpLocationRepository;
    private final BusinessClock businessClock;

    @Scheduled(cron = "0 0 12 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(name = "MonthlyStatementJob", lockAtMostFor = "PT1H", lockAtLeastFor = "PT5M")
    public void generateLastMonthStatements() {
        YearMonth month = YearMonth.from(businessClock.today()).minusMonths(1);
        List<Long> pumpIds = pumpLocationRepository.findAllIds();
        for (Long pumpId : pumpIds) {
            try {
                MonthlyStatementService.GenerationResult result = statementService.generateForPump(pumpId, month);
                log.info("Monthly statements for pump={} month={}: written={}, skipped={}, failedClientIds={}",
                        pumpId, month, result.written(), result.skipped(), result.failedClientIds());
            } catch (RuntimeException e) {
                log.error("Monthly statements failed for pump={} month={}: {}", pumpId, month, e.getMessage(), e);
            }
        }
    }
}
