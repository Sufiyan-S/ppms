package com.ppms.auth;

import com.ppms.support.TestDates;
import com.ppms.common.exception.TooManyRequestsException;
import com.ppms.common.time.BusinessClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoginRateLimiterServiceTest {

    @Mock private LoginAttemptRepository attemptRepository;
    @Mock private BusinessClock businessClock;

    private LoginRateLimiterService limiter;

    @BeforeEach
    void createLimiter() {
        limiter = new LoginRateLimiterService(attemptRepository, businessClock);
    }

    @Test
    void loginIsAllowedWhileTheAttemptIsWithinBothLimits() {
        recordedAttemptGetsId(41L);
        when(businessClock.now()).thenReturn(TestDates.now());
        when(attemptRepository.countRecentFailures(eq("9000000001"), any())).thenReturn(5L);
        when(attemptRepository.countRecentFailuresByIp(eq("10.0.0.1"), any())).thenReturn(20L);

        assertThat(limiter.startLoginAttempt("9000000001", "10.0.0.1")).isEqualTo(41L);
        verify(attemptRepository, never()).deleteById(any());
    }

    @Test
    void sixthAttemptForAPhoneIsBlockedAndNotKept() {
        recordedAttemptGetsId(42L);
        when(businessClock.now()).thenReturn(TestDates.now());
        when(attemptRepository.countRecentFailures(eq("9000000001"), any())).thenReturn(6L);

        assertThatThrownBy(() -> limiter.startLoginAttempt("9000000001", "10.0.0.1"))
                .isInstanceOf(TooManyRequestsException.class);
        verify(attemptRepository).deleteById(42L);
    }

    @Test
    void twentyFirstAttemptFromAnIpIsBlockedForAnyPhone() {
        recordedAttemptGetsId(43L);
        when(businessClock.now()).thenReturn(TestDates.now());
        when(attemptRepository.countRecentFailures(eq("9000000002"), any())).thenReturn(1L);
        when(attemptRepository.countRecentFailuresByIp(eq("10.0.0.9"), any())).thenReturn(21L);

        assertThatThrownBy(() -> limiter.startLoginAttempt("9000000002", "10.0.0.9"))
                .isInstanceOf(TooManyRequestsException.class);
        verify(attemptRepository).deleteById(43L);
    }

    @Test
    void attemptIsRecordedAsAFailureBeforeThePasswordIsChecked() {
        recordedAttemptGetsId(44L);
        when(businessClock.now()).thenReturn(TestDates.now());

        limiter.startLoginAttempt("9000000003", null);

        ArgumentCaptor<LoginAttempt> saved = ArgumentCaptor.forClass(LoginAttempt.class);
        verify(attemptRepository).save(saved.capture());
        assertThat(saved.getValue().isSuccess()).isFalse();
        verify(attemptRepository, never()).countRecentFailuresByIp(any(), any());
    }

    @Test
    void resetEmailsForOnePhoneStopSilentlyAfterThreeRequests() {
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.isResetEmailAllowed("9000000003", "10.0.0." + i)).isTrue();
        }

        assertThat(limiter.isResetEmailAllowed("9000000003", "10.0.0.99")).isFalse();
    }

    @Test
    void resetRequestsFromOneIpAreRefusedAfterTenAttempts() {
        for (int i = 0; i < 10; i++) {
            limiter.isResetEmailAllowed("90000001" + String.format("%02d", i), "10.1.1.1");
        }

        assertThatThrownBy(() -> limiter.isResetEmailAllowed("9000000200", "10.1.1.1"))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void resetRequestsFromOneIpv6Slash64ShareTheIpLimit() {
        for (int i = 0; i < 10; i++) {
            limiter.isResetEmailAllowed("90000003" + String.format("%02d", i), "2001:db8:5:5::" + (i + 1));
        }

        assertThatThrownBy(() -> limiter.isResetEmailAllowed("9000000400", "2001:db8:5:5:ffff::1"))
                .isInstanceOf(TooManyRequestsException.class);
    }

    private void recordedAttemptGetsId(Long id) {
        when(attemptRepository.save(any(LoginAttempt.class))).thenReturn(LoginAttempt.builder().id(id).build());
    }
}
