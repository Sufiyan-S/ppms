package com.ppms.dayclose;

import com.ppms.credit.CreditClient;
import com.ppms.credit.CreditClientRepository;
import com.ppms.credit.CreditPayment;
import com.ppms.credit.CreditPaymentRepository;
import com.ppms.credit.PaymentMode;
import com.ppms.expense.ExpenseApprovalStatus;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.support.PostgresTestContainerConfig;
import com.ppms.support.TestDates;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import com.ppms.user.UserRole;
import com.ppms.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestContainerConfig.class)
class DayPendingApprovalRepositoryTest {

    private static final LocalDate RECORDED_ON = TestDates.today().minusDays(10);
    private static final LocalDate CHEQUE_DATE = TestDates.today().minusDays(3);

    @Autowired private UserRepository userRepository;
    @Autowired private PumpLocationRepository pumpLocationRepository;
    @Autowired private CreditClientRepository clientRepository;
    @Autowired private CreditPaymentRepository paymentRepository;
    @Autowired private DayPendingApprovalRepository pendingApprovalRepository;

    private User owner;
    private PumpLocation pump;
    private CreditClient client;

    @BeforeEach
    void createPumpAndClient() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        owner = userRepository.save(User.builder()
                .employeeId("EMP-" + unique)
                .fullName("Owner " + unique)
                .phoneNumber("8" + String.format("%09d", Math.abs(System.nanoTime()) % 1_000_000_000L))
                .passwordHash("hash")
                .role(UserRole.OWNER)
                .status(UserStatus.ACTIVE)
                .dateOfJoining(TestDates.today())
                .build());
        pump = pumpLocationRepository.save(PumpLocation.builder()
                .ownerId(owner.getId())
                .name("Pump " + unique)
                .address("Address")
                .maxDuCount(4)
                .build());
        client = clientRepository.save(CreditClient.builder().pumpId(pump.getId()).name("Client " + unique).build());
    }

    @Test
    void pendingPostDatedChequeWaitsOnItsChequeDateNotOnTheDayItWasRecorded() {
        pendingPayment("1000.00", RECORDED_ON, CHEQUE_DATE);
        pendingPayment("200.00", RECORDED_ON, null);
        pendingPayment("50.00", RECORDED_ON, RECORDED_ON);

        DayPendingApprovalRepository.PendingTotal recordedDay = pendingApprovalRepository
                .pendingCreditPaymentsOn(pump.getId(), RECORDED_ON);
        DayPendingApprovalRepository.PendingTotal chequeDay = pendingApprovalRepository
                .pendingCreditPaymentsOn(pump.getId(), CHEQUE_DATE);

        assertThat(recordedDay.getItemCount()).isEqualTo(2);
        assertThat(recordedDay.getAmount()).isEqualByComparingTo("250.00");
        assertThat(chequeDay.getItemCount()).isEqualTo(1);
        assertThat(chequeDay.getAmount()).isEqualByComparingTo("1000.00");
    }

    private void pendingPayment(String amount, LocalDate paidAt, LocalDate chequeDate) {
        paymentRepository.saveAndFlush(CreditPayment.builder()
                .pumpId(pump.getId())
                .clientId(client.getId())
                .amount(new BigDecimal(amount))
                .paidAt(paidAt)
                .paymentMode(chequeDate != null ? PaymentMode.CHEQUE : PaymentMode.CASH)
                .referenceNo(chequeDate != null ? "CHQ-" + amount : null)
                .chequeBank(chequeDate != null ? "SBI" : null)
                .chequeDate(chequeDate)
                .recordedById(owner.getId())
                .paymentApprovalStatus(ExpenseApprovalStatus.PENDING_APPROVAL)
                .build());
    }
}
