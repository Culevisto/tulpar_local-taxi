package kg.tulpar.identity.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.domain.TokenHasher;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Function;

@Service
public class RefreshTokenService {

    public record TokenPair(
            String accessToken,
            Instant accessTokenExpiresAt,
            String refreshToken,
            Instant refreshTokenExpiresAt
    ) {
    }

    public record RotatedSubject(UUID subjectId, TokenPair tokens) {
    }

    private final RefreshTokenJpaRepository refreshTokenRepo;
    private final RefreshTokenTxHelper txHelper;
    private final TokenHasher tokenHasher;
    private final JwtTokenService jwtTokenService;
    private final TimeProvider timeProvider;
    private final long refreshTokenTtlDays;

    public RefreshTokenService(
            RefreshTokenJpaRepository refreshTokenRepo,
            RefreshTokenTxHelper txHelper,
            TokenHasher tokenHasher,
            JwtTokenService jwtTokenService,
            TimeProvider timeProvider,
            TulparProperties properties
    ) {
        this.refreshTokenRepo = refreshTokenRepo;
        this.txHelper = txHelper;
        this.tokenHasher = tokenHasher;
        this.jwtTokenService = jwtTokenService;
        this.timeProvider = timeProvider;
        this.refreshTokenTtlDays = properties.security().refreshTokenTtlDays() > 0
                ? properties.security().refreshTokenTtlDays()
                : 30L;
    }

    @Transactional
    public TokenPair issueNewFamily(
            UUID subjectId,
            UserRole role,
            RefreshTokenEntity.SubjectType subjectType,
            String audience
    ) {
        Instant now = timeProvider.now();
        String rawRefresh = tokenHasher.generateOpaqueToken("rt_live_");
        Instant refreshExpiry = now.plus(refreshTokenTtlDays, ChronoUnit.DAYS);
        RefreshTokenEntity entity = new RefreshTokenEntity(
                subjectId,
                subjectType,
                UUID.randomUUID(),
                tokenHasher.sha256Hex(rawRefresh),
                refreshExpiry,
                now
        );
        refreshTokenRepo.save(entity);
        JwtTokenService.IssuedAccessToken access = jwtTokenService.issueAccessToken(subjectId, role, audience);
        return new TokenPair(access.token(), access.expiresAt(), rawRefresh, refreshExpiry);
    }

    public RotatedSubject rotate(
            String rawRefreshToken,
            RefreshTokenEntity.SubjectType expectedType,
            String audience,
            Function<UUID, UserRole> activeRoleLoader
    ) {
        RefreshTokenTxHelper.RotateDecision decision =
                txHelper.lockAndRotate(rawRefreshToken, expectedType, audience, activeRoleLoader);
        return switch (decision.outcome()) {
            case ROTATED -> decision.subject();
            case NOT_FOUND -> throw new TulparException(
                    ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token not recognized.");
            case AUDIENCE_MISMATCH -> throw new TulparException(
                    ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token audience mismatch.");
            case REUSED -> throw new TulparException(
                    ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token reuse detected; token family revoked.");
            case EXPIRED -> throw new TulparException(
                    ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token expired.");
        };
    }

    @Transactional
    public void revokeSingle(String rawRefreshToken, UUID subjectId, RefreshTokenEntity.SubjectType expectedType) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String hash = tokenHasher.sha256Hex(rawRefreshToken);
        refreshTokenRepo.findByTokenHash(hash).ifPresent(token -> {
            if (token.getSubjectType() == expectedType && token.getSubjectId().equals(subjectId) && !token.isRevoked()) {
                token.revoke(timeProvider.now(), null);
                refreshTokenRepo.save(token);
            }
        });
    }

    @Transactional
    public void revokeAll(RefreshTokenEntity.SubjectType subjectType, UUID subjectId) {
        refreshTokenRepo.revokeAllForSubject(subjectType, subjectId, timeProvider.now());
    }
}
