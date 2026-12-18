package kg.tulpar.identity.infrastructure.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Service
public class RateLimiterService {

    private final Cache<String, Bucket> otpCooldownBuckets = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofMinutes(5))
            .maximumSize(50_000)
            .build();

    private final Cache<String, Bucket> otpHourlyPhoneBuckets = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofHours(2))
            .maximumSize(50_000)
            .build();

    private final Cache<String, Bucket> otpHourlyIpBuckets = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofHours(2))
            .maximumSize(50_000)
            .build();

    private final Cache<String, Bucket> staffLoginBuckets = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofMinutes(30))
            .maximumSize(20_000)
            .build();

    public void checkOtpRequestLimits(String phoneE164, String clientIp) {
        consumeOrThrow(
                otpCooldownBuckets,
                "cd:" + phoneE164,
                Bandwidth.builder().capacity(1).refillIntervally(1, Duration.ofSeconds(60)).build(),
                "OTP resend cooldown active. Please wait before requesting another code."
        );
        consumeOrThrow(
                otpHourlyPhoneBuckets,
                "ph:" + phoneE164,
                Bandwidth.builder().capacity(5).refillIntervally(5, Duration.ofHours(1)).build(),
                "Hourly OTP limit exceeded for this phone number."
        );
        consumeOrThrow(
                otpHourlyIpBuckets,
                "ip:" + (clientIp != null ? clientIp : "unknown"),
                Bandwidth.builder().capacity(20).refillIntervally(20, Duration.ofHours(1)).build(),
                "Hourly OTP limit exceeded for this IP address."
        );
    }

    public void checkStaffLoginAttempt(String email, String clientIp) {
        String key = email.toLowerCase() + "|" + (clientIp != null ? clientIp : "unknown");
        consumeOrThrow(
                staffLoginBuckets,
                key,
                Bandwidth.builder().capacity(5).refillIntervally(5, Duration.ofMinutes(15)).build(),
                "Too many failed staff login attempts. Please retry later."
        );
    }

    public void resetStaffLoginLimit(String email, String clientIp) {
        String key = email.toLowerCase() + "|" + (clientIp != null ? clientIp : "unknown");
        staffLoginBuckets.invalidate(key);
    }

    private void consumeOrThrow(
            Cache<String, Bucket> cache,
            String key,
            Bandwidth limit,
            String message
    ) {
        Bucket bucket = cache.get(key, k -> Bucket.builder().addLimit(limit).build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long waitSeconds = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
            throw new TulparException(ErrorCode.RATE_LIMIT_EXCEEDED, message, waitSeconds);
        }
    }
}
