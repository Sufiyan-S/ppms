package com.ppms.credit;

import com.ppms.common.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CreditBalanceLookupLimiterTest {

    private final CreditBalanceLookupLimiter limiter = new CreditBalanceLookupLimiter();

    @Test
    void addressesInOneIpv6Slash64ShareTheLookupLimit() {
        for (int i = 1; i <= CreditBalanceLookupLimiter.MAX_LOOKUPS_PER_IP; i++) {
            limiter.checkLookupAllowed("2001:db8:7:7::" + Integer.toHexString(i));
        }

        assertThatThrownBy(() -> limiter.checkLookupAllowed("2001:db8:7:7::ffff"))
                .isInstanceOf(TooManyRequestsException.class);
        assertThatNoException().isThrownBy(() -> limiter.checkLookupAllowed("2001:db8:7:8::1"));
    }
}
