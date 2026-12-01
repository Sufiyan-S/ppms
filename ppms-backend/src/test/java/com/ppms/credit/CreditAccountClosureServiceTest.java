package com.ppms.credit;

import com.ppms.audit.AuditService;
import com.ppms.common.time.BusinessClock;
import com.ppms.dayclose.ClosedDayGuard;
import com.ppms.report.BalanceSheetStalenessService;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CreditAccountClosureServiceTest {

    private static final long PUMP_ID = 7L;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private final CreditClientAccessService clientAccessService = mock(CreditClientAccessService.class);
    private final CreditClientRepository clientRepository = mock(CreditClientRepository.class);
    private final CreditAccountPolicyService accountPolicyService = mock(CreditAccountPolicyService.class);
    private final CreditInterestService interestService = mock(CreditInterestService.class);
    private final CreditAdjustmentRepository adjustmentRepository = mock(CreditAdjustmentRepository.class);
    private final BusinessClock businessClock = mock(BusinessClock.class);

    private final CreditAccountClosureService service = new CreditAccountClosureService(clientAccessService,
            clientRepository, accountPolicyService, interestService, adjustmentRepository,
            mock(CreditDepositRepository.class), mock(CreditPaymentRepository.class), mock(ClosedDayGuard.class),
            mock(AuditService.class), businessClock, mock(BalanceSheetStalenessService.class));

    private final CreditClient client = CreditClient.builder().id(1L).pumpId(PUMP_ID).name("Fleet Co").build();
    private final User owner = User.builder().id(9L).role(UserRole.OWNER).fullName("Owner").build();

    @BeforeEach
    void givenClientOwing() {
        when(businessClock.today()).thenReturn(TODAY);
        when(clientAccessService.requireClientForPump(PUMP_ID, 1L)).thenReturn(client);
        when(accountPolicyService.lockLimitHolder(client)).thenReturn(client);
        when(interestService.computeOutstandingWithChildren(1L)).thenReturn(new BigDecimal("5000.00"));
        when(adjustmentRepository.save(any())).thenAnswer(call -> {
            CreditAdjustment adjustment = call.getArgument(0);
            adjustment.setId(3L);
            return adjustment;
        });
    }

    @Test
    void partialWriteOffKeepsTheRestOverdueAndBearingInterest() {
        service.writeOff(PUMP_ID, 1L, new BigDecimal("2000"), "Settled for less", owner);

        assertThat(client.getWrittenOffOn()).isNull();
    }

    @Test
    void writeOffThatClearsTheBalanceStopsInterestAndChasingFromToday() {
        service.writeOff(PUMP_ID, 1L, null, "Client gone", owner);

        assertThat(client.getWrittenOffOn()).isEqualTo(TODAY);
    }
}
