package com.ppms.dayclose;

import com.ppms.common.exception.BusinessException;
import com.ppms.expense.ExpenseApprovalService;
import com.ppms.expense.ExpenseApprovalStatus;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.LockContention;
import com.ppms.support.TestDates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Writes dated on a day, its close, its approval and its re-open run one after the other instead of interleaving. */
class DayCloseLockingIntegrationTest extends ApiIntegrationTest {

    private static final LocalDate TODAY = TestDates.today();
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    @Autowired private DayCloseRepository dayCloseRepository;
    @Autowired private DayCloseVersionRepository versionRepository;
    @Autowired private DayCloseService dayCloseService;
    @Autowired private ExpenseApprovalService expenseApprovalService;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

    private PumpSetup setup;
    private LockContention lockContention;

    @BeforeEach
    void createPump() throws Exception {
        setup = createPumpWithStock("0");
        lockContention = new LockContention(transactionTemplate, jdbcTemplate);
        loginAs(setup.owner());
    }

    @Test
    void writeDatedOnADayBeingClosedWaitsForTheCloseAndIsThenRefused() throws Exception {
        LockContention.Outcome<MvcResult> write = lockContention.competitorOf(
                () -> dayCloseRepository.lockDayForClosing(setup.pumpId(), YESTERDAY.toEpochDay()),
                () -> dayCloseRepository.save(closedDay(YESTERDAY)),
                () -> perform(post("/api/pumps/{pumpId}/cash-events", setup.pumpId()), setup.owner(),
                        Map.of("eventType", "CASH_IN", "amount", new BigDecimal("100.00"), "description", "Late cash",
                                "eventDate", YESTERDAY.toString())).andReturn());

        assertThat(write.failure()).isNull();
        assertThat(write.value().getResponse().getStatus()).isEqualTo(400);
        assertThat(write.value().getResponse().getContentAsString()).contains("\"code\":\"DAY_CLOSED\"");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM cash_events WHERE pump_id = ?", Long.class,
                setup.pumpId())).isZero();
    }

    @Test
    void approvalWaitsForAReopenOfTheSameDayAndThenFindsItReopened() throws Exception {
        DayClose close = dayCloseRepository.save(closedDay(YESTERDAY));
        versionRepository.save(DayCloseVersion.builder()
                .dayCloseId(close.getId())
                .version(1)
                .summary(DaySummaryBuilder.build(DaySummaryBuilderTest.figures().businessDate(YESTERDAY).build(), TestDates.now()))
                .closedByUserId(setup.manager().getId())
                .closedAt(TestDates.now())
                .build());

        LockContention.Outcome<DayCloseDetailResponse> approval = lockContention.competitorOf(
                () -> pumpLocationRepository.findByIdForUpdate(setup.pumpId()).orElseThrow(),
                () -> dayCloseService.reopen(setup.pumpId(), YESTERDAY, new ReopenDayRequest("Late bill"), setup.owner()),
                () -> dayCloseService.approve(setup.pumpId(), YESTERDAY, setup.owner()));

        assertThat(approval.failure()).isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.getCode()).isEqualTo("DAY_CLOSE_NOT_AWAITING_APPROVAL"));
        assertThat(dayCloseRepository.findByPumpIdAndBusinessDate(setup.pumpId(), YESTERDAY).orElseThrow().getStatus())
                .isEqualTo(DayCloseStatus.REOPENED);
    }

    @Test
    void secondApprovalOfAnExpenseWaitsForTheFirstAndPaysItOutOnce() throws Exception {
        perform(post("/api/pumps/{pumpId}/cash-events", setup.pumpId()), setup.owner(),
                Map.of("eventType", "OPENING_BALANCE", "amount", new BigDecimal("5000.00"), "description", "Safe",
                        "eventDate", TODAY.toString())).andExpect(status().isCreated());
        long expenseId = json(perform(post("/api/pumps/{pumpId}/expenses", setup.pumpId()), setup.manager(),
                Map.of("category", "MAINTENANCE", "amount", new BigDecimal("4000.00"), "description", "Pump motor",
                        "expenseDate", TODAY.toString(), "paidFrom", "SAFE"))
                .andExpect(status().isCreated())).get("id").asLong();

        LockContention.Outcome<?> second = lockContention.competitorOf(
                () -> pumpLocationRepository.findByIdForUpdate(setup.pumpId()).orElseThrow(),
                () -> expenseApprovalService.review(setup.pumpId(), expenseId, ExpenseApprovalStatus.APPROVED, null,
                        setup.owner()),
                () -> expenseApprovalService.review(setup.pumpId(), expenseId, ExpenseApprovalStatus.APPROVED, null,
                        setup.admin()));

        assertThat(second.failure()).isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.getCode()).isEqualTo("EXPENSE_NOT_PENDING_APPROVAL"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM cash_events WHERE pump_id = ? AND event_type = 'CASH_OUT'", Long.class,
                setup.pumpId())).isEqualTo(1);
    }

    private DayClose closedDay(LocalDate date) {
        return DayClose.builder()
                .pumpId(setup.pumpId())
                .businessDate(date)
                .status(DayCloseStatus.CLOSED)
                .currentVersion(1)
                .closedByUserId(setup.manager().getId())
                .closedAt(TestDates.now())
                .build();
    }
}
