package kg.tulpar.identity.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenJpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class RefreshTokenTxHelper {

    private final RefreshTokenJpaRepository refreshTokenRepo;
    private final TimeProvider timeProvider;

    public RefreshTokenTxHelper(RefreshTokenJpaRepository refreshTokenRepo, TimeProvider timeProvider) {
        this.refreshTokenRepo = refreshTokenRepo;
        this.timeProvider = timeProvider;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeFamilyInNewTx(UUID familyId) {
        refreshTokenRepo.revokeFamily(familyId, timeProvider.now());
    }
}
