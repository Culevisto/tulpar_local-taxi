package kg.tulpar.sharing.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.sharing.infrastructure.persistence.ShareTripJdbcRepository;
import kg.tulpar.trip.domain.ShareTokenValidationPort;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import kg.tulpar.trip.domain.TripQueryPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Primary;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

@Service
@Primary
public class ShareTripService implements
        ShareTokenValidationPort,
        TripDefaultPortsConfig.TripShareSnapshotPort {

    private static final Duration SHARE_TTL = Duration.ofHours(4);
    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record CreateShareResponse(
            String token,
            String shareUrl,
            Instant expiresAt
    ) {
    }

    public record PublicVehicleView(String make, String model, String color, String plateNumber) {
    }

    public record PublicLocationView(double lat, double lng, Double heading, Instant updatedAt) {
    }

    public record PublicTrackResponse(
            TripStatus status,
            String driverFirstName,
            PublicVehicleView vehicle,
            String pickupAddress,
            String dropoffAddress,
            double progressPercent,
            Integer etaSeconds,
            String routePolyline,
            PublicLocationView driverLocation,
            Instant completedAt
    ) {
    }

    public record StompTrackUpdate(
            String eventType,
            TripStatus status,
            double lat,
            double lng,
            Double heading,
            int etaSeconds,
            double progressPercent,
            Instant timestamp
    ) {
    }

    public record StompTrackTerminated(
            String eventType,
            String status,
            Instant completedAt
    ) {
    }

    public record TrackTerminatedEvent(String rawToken, String status, Instant timestamp) {
    }

    private final ShareTripJdbcRepository repo;
    private final TripQueryPort tripQueryPort;
    private final SimpMessagingTemplate messagingTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;
    private final String baseUrl;
    private final Cache<UUID, String> activeTokensByTrip = Caffeine.newBuilder()
            .expireAfterWrite(SHARE_TTL)
            .maximumSize(5000)
            .build();

    public ShareTripService(
            ShareTripJdbcRepository repo,
            TripQueryPort tripQueryPort,
            SimpMessagingTemplate messagingTemplate,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider,
            TulparProperties properties
    ) {
        this.repo = repo;
        this.tripQueryPort = tripQueryPort;
        this.messagingTemplate = messagingTemplate;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
        String configured = properties.publicTrackBaseUrl();
        this.baseUrl = (configured == null || configured.isBlank())
                ? "https://tulpar.kg/track"
                : configured.replaceAll("/+$", "");
    }

    @Transactional
    public CreateShareResponse createShareLink(UUID tripId, UUID commuterId) {
        TripQueryPort.TripAuthorizationSnapshot trip = tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));

        if (!commuterId.equals(trip.commuterId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the trip commuter can share tracking links.");
        }
        if (trip.status().isTerminal()) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Cannot create share link for a terminal trip."
            );
        }

        Instant now = timeProvider.now();
        repo.revokeAllForTrip(tripId, now);

        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = now.plus(SHARE_TTL);

        repo.insertToken(UUID.randomUUID(), tripId, ShareTripJdbcRepository.sha256Hex(rawToken), expiresAt, now);
        activeTokensByTrip.put(tripId, rawToken);

        return new CreateShareResponse(rawToken, buildShareUrl(rawToken), expiresAt);
    }

    @Transactional
    public void revokeShareLinks(UUID tripId, UUID commuterId) {
        TripQueryPort.TripAuthorizationSnapshot trip = tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        if (!commuterId.equals(trip.commuterId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the trip commuter can revoke share links.");
        }
        Instant now = timeProvider.now();
        repo.revokeAllForTrip(tripId, now);
        String cachedToken = activeTokensByTrip.getIfPresent(tripId);
        activeTokensByTrip.invalidate(tripId);
        if (cachedToken != null) {
            eventPublisher.publishEvent(new TrackTerminatedEvent(cachedToken, "REVOKED", now));
        }
    }

    @Transactional(readOnly = true)
    public PublicTrackResponse getPublicTrack(String rawToken) {
        Instant now = timeProvider.now();
        ShareTripJdbcRepository.ShareTokenRow tokenRow = repo.findByRawToken(rawToken)
                .orElseThrow(() -> new TulparException(
                        ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED,
                        "Share link has expired or does not exist."
                ));
        if (!tokenRow.isActiveAt(now)) {
            throw new TulparException(
                    ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED,
                    "Share link has been revoked or has expired."
            );
        }

        TripQueryPort.PublicTrackSnapshot snap = tripQueryPort.findPublicTrackSnapshot(tokenRow.tripId())
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));

        boolean isTerminal = snap.status().isTerminal();
        PublicVehicleView vehicleView = snap.vehicle() == null ? null : new PublicVehicleView(
                snap.vehicle().make(), snap.vehicle().model(), snap.vehicle().color(), snap.vehicle().plateNumber());

        PublicLocationView locationView = (!isTerminal && snap.currentLocation() != null)
                ? new PublicLocationView(
                snap.currentLocation().lat(),
                snap.currentLocation().lng(),
                snap.currentLocation().heading(),
                snap.currentLocation().updatedAt())
                : null;

        double progress = snap.status() == TripStatus.COMPLETED ? 100.0 : snap.progressPercent();
        Integer etaSeconds = isTerminal ? null : snap.etaSeconds();
        String polyline = isTerminal ? null : snap.routePolyline();

        return new PublicTrackResponse(
                snap.status(),
                snap.driverFirstName(),
                vehicleView,
                snap.pickupAddress(),
                snap.dropoffAddress(),
                progress,
                etaSeconds,
                polyline,
                locationView,
                snap.completedAt()
        );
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
                    String cachedToken = activeTokensByTrip.getIfPresent(tripId);
                    String shareUrl = cachedToken != null ? buildShareUrl(cachedToken) : null;
                    return new TripDefaultPortsConfig.ShareTripSummary(true, shareUrl, row.expiresAt());
                });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDriverLocationUpdated(TripDomainEvents.DriverLocationUpdatedEvent event) {
        String rawToken = activeTokensByTrip.getIfPresent(event.tripId());
        if (rawToken == null) {
            return;
        }
        TripStatus status = tripQueryPort.findAuthorizationSnapshot(event.tripId())
                .map(TripQueryPort.TripAuthorizationSnapshot::status)
                .orElse(TripStatus.IN_PROGRESS);
        if (status.isTerminal()) {
            return;
        }
        StompTrackUpdate msg = new StompTrackUpdate(
                "TRACK_UPDATE",
                status,
                event.lat(),
                event.lng(),
                event.heading(),
                event.etaSeconds(),
                event.progressPercent(),
                event.timestamp()
        );
        messagingTemplate.convertAndSend("/topic/track/" + rawToken, msg);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripStatusChanged(TripDomainEvents.TripStatusChangedEvent event) {
        if (!event.status().isTerminal()) {
            return;
        }
        String rawToken = activeTokensByTrip.getIfPresent(event.tripId());
        activeTokensByTrip.invalidate(event.tripId());
        if (rawToken != null) {
            messagingTemplate.convertAndSend(
                    "/topic/track/" + rawToken,
                    new StompTrackTerminated("TRACK_TERMINATED", event.status().name(), event.timestamp())
            );
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTrackTerminated(TrackTerminatedEvent event) {
        messagingTemplate.convertAndSend(
                "/topic/track/" + event.rawToken(),
                new StompTrackTerminated("TRACK_TERMINATED", event.status(), event.timestamp())
        );
    }

    private String buildShareUrl(String rawToken) {
        return baseUrl + "/" + rawToken;
    }
}
