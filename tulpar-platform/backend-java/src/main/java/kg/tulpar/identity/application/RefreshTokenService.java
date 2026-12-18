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
        return createAndSavePair(subjectId, role, subjectType, audience, UUID.randomUUID());
    }

    @Transactional
    public RotatedSubject rotate(
            String rawRefreshToken,
            RefreshTokenEntity.SubjectType expectedType,
            String audience,
            Function<UUID, UserRole> activeRoleLoader
    ) {
        Instant now = timeProvider.now();
        String hash = tokenHasher.sha256Hex(rawRefreshToken);
        RefreshTokenEntity existing = refreshTokenRepo.findByTokenHash(hash)
                .orElseThrow(() -> new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token not recognized."));

        if (existing.getSubjectType() != expectedType) {
            throw new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token audience mismatch.");
        }
        if (existing.isRevoked()) {
            txHelper.revokeFamilyInNewTx(existing.getFamilyId());
            throw new TulparException(
                    ErrorCode.REFRESH_TOKEN_INVALID,
                    "Refresh token reuse detected; token family revoked."
            );
        }
        if (existing.isExpired(now)) {
            throw new TulparException(ErrorCode.REFRESH_TOKEN_INVALID, "Refresh token expired.");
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
        return new RotatedSubject(
                existing.getSubjectId(),
                new TokenPair(access.token(), access.expiresAt(), newRawRefresh, newRefreshExpiry)
        );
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

    private TokenPair createAndSavePair(
            UUID subjectId,
            UserRole role,
            RefreshTokenEntity.SubjectType subjectType,
            String audience,
            UUID familyId
    ) {
        Instant now = timeProvider.now();
        String rawRefresh = tokenHasher.generateOpaqueToken("rt_live_");
        Instant refreshExpiry = now.plus(refreshTokenTtlDays, ChronoUnit.DAYS);
        RefreshTokenEntity entity = new RefreshTokenEntity(
                subjectId,
                subjectType,
                familyId,
                tokenHasher.sha256Hex(rawRefresh),
                refreshExpiry,
                now
        );
        refreshTokenRepo.save(entity);
        JwtTokenService.IssuedAccessToken access = jwtTokenService.issueAccessToken(subjectId, role, audience);
        return new TokenPair(access.token(), access.expiresAt(), rawRefresh, refreshExpiry);
    }
}
