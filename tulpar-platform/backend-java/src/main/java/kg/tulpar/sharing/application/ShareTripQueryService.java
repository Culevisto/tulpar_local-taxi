package kg.tulpar.sharing.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.sharing.infrastructure.persistence.ShareTripJdbcRepository;
import kg.tulpar.trip.domain.ShareTokenValidationPort;
import kg.tulpar.trip.domain.TripShareSnapshotPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure read-only share-token validation and trip-share summary lookup without trip-module cycles.
 */
@Service
public class ShareTripQueryService implements
        ShareTokenValidationPort,
        TripShareSnapshotPort {

    private final ShareTripJdbcRepository repo;
    private final ActiveShareTokenStore tokenStore;
    private final ShareTokenCipher tokenCipher;
    private final TimeProvider timeProvider;

    public ShareTripQueryService(
            ShareTripJdbcRepository repo,
            ActiveShareTokenStore tokenStore,
            ShareTokenCipher tokenCipher,
            TimeProvider timeProvider
    ) {
        this.repo = repo;
        this.tokenStore = tokenStore;
        this.tokenCipher = tokenCipher;
        this.timeProvider = timeProvider;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> resolveActiveTripId(String rawShareToken) {
        if (rawShareToken == null || rawShareToken.isBlank()) {
            return Optional.empty();
        }
        Instant now = timeProvider.now();
        return repo.findByRawToken(rawShareToken.trim())
                .filter(row -> row.isActiveAt(now))
                .map(ShareTripJdbcRepository.ShareTokenRow::tripId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripShareSnapshotPort.ShareTripSummary> findActiveByTripId(UUID tripId) {
        Instant now = timeProvider.now();
        return repo.findLatestActiveByTripId(tripId, now)
                .map(row -> {
                    String rawToken = tokenStore.getIfPresent(tripId);
                    if (rawToken == null) {
                        rawToken = tokenCipher.decrypt(row.tokenEncrypted()).orElse(null);
                        if (rawToken != null) {
                            tokenStore.put(tripId, rawToken);
                        }
                    }
                    String shareUrl = rawToken != null ? tokenStore.buildShareUrl(rawToken) : null;
                    return new TripShareSnapshotPort.ShareTripSummary(true, shareUrl, row.expiresAt());
                });
    }
}
