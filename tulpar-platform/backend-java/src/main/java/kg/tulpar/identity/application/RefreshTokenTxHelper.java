package kg.tulpar.identity.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.domain.TokenHasher;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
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
    private final long refreshGraceSeconds;
    private final Cache<String, RefreshTokenService.RotatedSubject> rotationGraceCache;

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
        this.refreshGraceSeconds = Math.max(0L, properties.security().refreshTokenGraceSeconds());
        this.rotationGraceCache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(Math.max(1L, this.refreshGraceSeconds)))
                .maximumSize(10_000)
                .build();
    }

    /**
     * Atomically locks the refresh token row with FOR UPDATE and performs either family revocation (on reuse)
     * or rotation in a single transaction, eliminating nested REQUIRES_NEW connection pool exhaustion.
     * Within the configured grace window after a normal rotation, replaying the just-rotated token returns
     * the exact same minted child pair (preventing accidental logout on rapid double page reloads).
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
            if (isWithinGraceWindow(existing, now)) {
                RefreshTokenService.RotatedSubject cached = rotationGraceCache.getIfPresent(hash);
                boolean childActive = existing.getReplacedById() != null
                        && refreshTokenRepo.findById(existing.getReplacedById())
                        .map(child -> !child.isRevoked() && !child.isExpired(now))
                        .orElse(false);
                if (cached != null && childActive) {
                    return new RotateDecision(RotateOutcome.ROTATED, cached);
                }
            }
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
        RefreshTokenService.RotatedSubject rotated = new RefreshTokenService.RotatedSubject(
                existing.getSubjectId(),
                new RefreshTokenService.TokenPair(access.token(), access.expiresAt(), newRawRefresh, newRefreshExpiry)
        );
        if (refreshGraceSeconds > 0L) {
            rotationGraceCache.put(hash, rotated);
        }
        return new RotateDecision(RotateOutcome.ROTATED, rotated);
    }

    private boolean isWithinGraceWindow(RefreshTokenEntity existing, Instant now) {
        if (refreshGraceSeconds <= 0L || existing.getReplacedById() == null || existing.getRevokedAt() == null) {
            return false;
        }
        long elapsedMs = Duration.between(existing.getRevokedAt(), now).toMillis();
        return elapsedMs >= 0 && elapsedMs <= refreshGraceSeconds * 1000L;
    }
}
