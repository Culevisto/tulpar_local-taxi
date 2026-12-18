package kg.tulpar.identity.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeEntity;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeJpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class OtpAttemptTxHelper {

    private final OtpChallengeJpaRepository otpRepo;
    private final TimeProvider timeProvider;

    public OtpAttemptTxHelper(OtpChallengeJpaRepository otpRepo, TimeProvider timeProvider) {
        this.otpRepo = otpRepo;
        this.timeProvider = timeProvider;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailedAttempt(UUID challengeId) {
        otpRepo.findById(challengeId).ifPresent(challenge -> {
            challenge.incrementAttempts();
            if (challenge.isExhausted()) {
                challenge.markConsumed(timeProvider.now());
            }
            otpRepo.save(challenge);
        });
    }
}
