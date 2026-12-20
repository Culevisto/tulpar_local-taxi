package kg.tulpar.identity.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.domain.TokenHasher;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Function;

@Component
public class RefreshTokenTxHelper {

    public enum RotateOutcome {
        ROTATED,
        NOT_FOUND,
        AUDIENCE_MISMATCH,
        REUSED,
        EXPIRED
    }

    public record RotateDecision(
            RotateOutcome outcome,
            RefreshTokenService.RotatedSubject subject
    ) {
    }

    private final RefreshTokenJpaRepository refreshTokenRepo;
    private final TokenHasher tokenHasher;
    private final JwtTokenService jwtTokenService;
    private final TimeProvider timeProvider;
    private final long refreshTokenTtlDays;

    public RefreshTokenTxHelper(
            RefreshTokenJpaRepository refreshTokenRepo,
            TokenHasher tokenHasher,
            JwtTokenService jwtTokenService,
            TimeProvider timeProvider,
            TulparProperties properties
    ) {
        this.refreshTokenRepo = refreshTokenRepo;
        this.tokenHasher = tokenHasher;
        this.jwtTokenService = jwtTokenService;
        this.timeProvider = timeProvider;
        this.refreshTokenTtlDays = properties.security().refreshTokenTtlDays() > 0
                ? properties.security().refreshTokenTtlDays()
                : 30L;
    }

    /**
     * Atomically locks the refresh token row with FOR UPDATE and performs either family revocation (on reuse)
     * or rotation in a single transaction, eliminating nested REQUIRES_NEW connection pool exhaustion.
     */
    @Transactional
    public RotateDecision lockAndRotate(
            String rawRefreshToken,
            RefreshTokenEntity.SubjectType expectedType,
            String audience,
            Function<UUID, UserRole> activeRoleLoader
    ) {
        Instant now = timeProvider.now();
        String hash = tokenHasher.sha256Hex(rawRefreshToken);
        var opt = refreshTokenRepo.findByTokenHashForUpdate(hash);
        if (opt.isEmpty()) {
            return new RotateDecision(RotateOutcome.NOT_FOUND, null);
        }
        RefreshTokenEntity existing = opt.get();
        if (existing.getSubjectType() != expectedType) {
            return new RotateDecision(RotateOutcome.AUDIENCE_MISMATCH, null);
        }
        if (existing.isRevoked()) {
            refreshTokenRepo.revokeFamily(existing.getFamilyId(), now);
            return new RotateDecision(RotateOutcome.REUSED, null);
        }
        if (existing.isExpired(now)) {
            return new RotateDecision(RotateOutcome.EXPIRED, null);
        }

        UserRole role = activeRoleLoader.apply(existing.getSubjectId());
        String newRawRefresh = tokenHasher.generateOpaqueToken("rt_live_");
        Instant newRefreshExpiry = now.plus(refreshTokenTtlDays, ChronoUnit.DAYS);
        RefreshTokenEntity child = new RefreshTokenEntity(
                existing.getSubjectId(),
                expectedType,
                existing.getFamilyId(),
                tokenHasher.sha256Hex(newRawRefresh),
                newRefreshExpiry,
                now
        );
        RefreshTokenEntity savedChild = refreshTokenRepo.save(child);
        existing.revoke(now, savedChild.getId());
        refreshTokenRepo.save(existing);

        JwtTokenService.IssuedAccessToken access = jwtTokenService.issueAccessToken(
                existing.getSubjectId(), role, audience);
        return new RotateDecision(
                RotateOutcome.ROTATED,
                new RefreshTokenService.RotatedSubject(
                        existing.getSubjectId(),
                        new RefreshTokenService.TokenPair(access.token(), access.expiresAt(), newRawRefresh, newRefreshExpiry)
                )
        );
    }
}
