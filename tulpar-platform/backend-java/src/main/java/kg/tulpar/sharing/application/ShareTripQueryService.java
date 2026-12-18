package kg.tulpar.sharing.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.sharing.infrastructure.persistence.ShareTripJdbcRepository;
import kg.tulpar.trip.domain.ShareTokenValidationPort;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure read-only share-token validation and trip-share summary lookup without trip-module cycles.
 */
@Service
@Primary
public class ShareTripQueryService implements
        ShareTokenValidationPort,
        TripDefaultPortsConfig.TripShareSnapshotPort {

    private final ShareTripJdbcRepository repo;
    private final ActiveShareTokenStore tokenStore;
    private final TimeProvider timeProvider;

    public ShareTripQueryService(
            ShareTripJdbcRepository repo,
            ActiveShareTokenStore tokenStore,
            TimeProvider timeProvider
    ) {
        this.repo = repo;
        this.tokenStore = tokenStore;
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
    public Optional<TripDefaultPortsConfig.ShareTripSummary> findActiveByTripId(UUID tripId) {
        Instant now = timeProvider.now();
        return repo.findLatestActiveByTripId(tripId, now)
                .map(row -> {
                    String cachedToken = tokenStore.getIfPresent(tripId);
                    String shareUrl = cachedToken != null ? tokenStore.buildShareUrl(cachedToken) : null;
                    return new TripDefaultPortsConfig.ShareTripSummary(true, shareUrl, row.expiresAt());
                });
    }
}
