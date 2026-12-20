package kg.tulpar.identity.infrastructure.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.EstimationProbe;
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
        String ipKey = "ip:" + (clientIp != null ? clientIp : "unknown");
        Bucket cooldown = getOrCreate(otpCooldownBuckets, "cd:" + phoneE164,
                Bandwidth.builder().capacity(1).refillIntervally(1, Duration.ofSeconds(60)).build());
        Bucket hourlyPhone = getOrCreate(otpHourlyPhoneBuckets, "ph:" + phoneE164,
                Bandwidth.builder().capacity(5).refillIntervally(5, Duration.ofHours(1)).build());
        Bucket hourlyIp = getOrCreate(otpHourlyIpBuckets, ipKey,
                Bandwidth.builder().capacity(20).refillIntervally(20, Duration.ofHours(1)).build());

        // Check availability across all limiters before consuming any token so a rejected check never burns sibling buckets.
        assertAvailable(cooldown, "OTP resend cooldown active. Please wait before requesting another code.");
        assertAvailable(hourlyPhone, "Hourly OTP limit exceeded for this phone number.");
        assertAvailable(hourlyIp, "Hourly OTP limit exceeded for this IP address.");

        consumeOrThrow(cooldown, "OTP resend cooldown active. Please wait before requesting another code.");
        consumeOrThrow(hourlyPhone, "Hourly OTP limit exceeded for this phone number.");
        consumeOrThrow(hourlyIp, "Hourly OTP limit exceeded for this IP address.");
    }

    public void checkStaffLoginAttempt(String email, String clientIp) {
        String key = email.toLowerCase() + "|" + (clientIp != null ? clientIp : "unknown");
        Bucket bucket = getOrCreate(
                staffLoginBuckets,
                key,
                Bandwidth.builder().capacity(5).refillIntervally(5, Duration.ofMinutes(15)).build()
        );
        consumeOrThrow(bucket, "Too many failed staff login attempts. Please retry later.");
    }

    public void resetStaffLoginLimit(String email, String clientIp) {
        String key = email.toLowerCase() + "|" + (clientIp != null ? clientIp : "unknown");
        staffLoginBuckets.invalidate(key);
    }

    private Bucket getOrCreate(Cache<String, Bucket> cache, String key, Bandwidth limit) {
        return cache.get(key, k -> Bucket.builder().addLimit(limit).build());
    }

    private void assertAvailable(Bucket bucket, String message) {
        EstimationProbe probe = bucket.estimateAbilityToConsume(1);
        if (!probe.canBeConsumed()) {
            long waitSeconds = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
            throw new TulparException(ErrorCode.RATE_LIMIT_EXCEEDED, message, waitSeconds);
        }
    }

    private void consumeOrThrow(Bucket bucket, String message) {
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long waitSeconds = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
            throw new TulparException(ErrorCode.RATE_LIMIT_EXCEEDED, message, waitSeconds);
        }
    }
}
