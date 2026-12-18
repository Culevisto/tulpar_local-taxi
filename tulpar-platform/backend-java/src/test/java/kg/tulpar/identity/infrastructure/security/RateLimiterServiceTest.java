package kg.tulpar.identity.infrastructure.security;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimiterServiceTest {

    @Test
    void enforces60SecondOtpCooldownWithRetryAfter() {
        RateLimiterService limiter = new RateLimiterService();
        limiter.checkOtpRequestLimits("+996700123456", "127.0.0.1");

        assertThatThrownBy(() -> limiter.checkOtpRequestLimits("+996700123456", "127.0.0.1"))
                .isInstanceOf(TulparException.class)
                .satisfies(ex -> {
                    TulparException te = (TulparException) ex;
                    assertThat(te.getErrorCode()).isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED);
                    assertThat(te.getRetryAfterSeconds()).isPositive();
                });
    }

    @Test
    void locksStaffLoginAfterFiveAttemptsAndResetsOnSuccess() {
        RateLimiterService limiter = new RateLimiterService();
        for (int i = 0; i < 5; i++) {
            limiter.checkStaffLoginAttempt("ops@tulpar.kg", "10.0.0.1");
        }
        assertThatThrownBy(() -> limiter.checkStaffLoginAttempt("ops@tulpar.kg", "10.0.0.1"))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED);

        limiter.resetStaffLoginLimit("ops@tulpar.kg", "10.0.0.1");
        limiter.checkStaffLoginAttempt("ops@tulpar.kg", "10.0.0.1");
    }
}
