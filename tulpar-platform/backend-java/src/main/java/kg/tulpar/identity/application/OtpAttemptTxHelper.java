package kg.tulpar.identity.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.identity.domain.OtpHasher;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeEntity;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeJpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Component
public class OtpAttemptTxHelper {

    public enum VerifyOutcome {
        VERIFIED,
        NOT_FOUND,
        EXPIRED,
        EXHAUSTED,
        INVALID_CODE
    }

    private final OtpChallengeJpaRepository otpRepo;
    private final OtpHasher otpHasher;
    private final TimeProvider timeProvider;

    public OtpAttemptTxHelper(OtpChallengeJpaRepository otpRepo, OtpHasher otpHasher, TimeProvider timeProvider) {
        this.otpRepo = otpRepo;
        this.otpHasher = otpHasher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public void saveChallenge(String phoneE164, String codeHash, Instant expiresAt, Instant now) {
        otpRepo.save(new OtpChallengeEntity(phoneE164, codeHash, expiresAt, now));
    }

    /**
     * Locks the active challenge row with FOR UPDATE so failed attempts persist cleanly and concurrent
     * verify requests cannot consume the same OTP twice or overflow MAX_ATTEMPTS.
     */
    @Transactional
    public VerifyOutcome verifyAndConsumeChallenge(String phoneE164, String otpCode) {
        Optional<OtpChallengeEntity> opt = otpRepo.findLatestUnconsumedForUpdate(phoneE164);
        if (opt.isEmpty()) {
            return VerifyOutcome.NOT_FOUND;
        }
        OtpChallengeEntity challenge = opt.get();
        Instant now = timeProvider.now();
        if (challenge.isExpired(now)) {
            return VerifyOutcome.EXPIRED;
        }
        if (challenge.isExhausted()) {
            challenge.markConsumed(now);
            otpRepo.save(challenge);
            return VerifyOutcome.EXHAUSTED;
        }
        if (!otpHasher.matches(phoneE164, otpCode, challenge.getCodeHash())) {
            challenge.incrementAttempts();
            if (challenge.isExhausted()) {
                challenge.markConsumed(now);
            }
            otpRepo.save(challenge);
            return VerifyOutcome.INVALID_CODE;
        }
        challenge.markConsumed(now);
        otpRepo.save(challenge);
        return VerifyOutcome.VERIFIED;
    }
}
