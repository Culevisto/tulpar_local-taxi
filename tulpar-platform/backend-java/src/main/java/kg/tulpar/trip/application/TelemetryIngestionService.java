package kg.tulpar.trip.application;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TelemetryIngestionService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryIngestionService.class);
    private static final double MAX_ACCURACY_METERS = 100.0;
    private static final double MAX_SPEED_KMH = 160.0;
    private static final int MIN_JITTER_METERS = 3;
    private static final long BROADCAST_THROTTLE_MS = 1000L;

    private final DriverAvailabilityPort driverAvailabilityPort;
    private final TripJdbcRepository tripRepo;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;
    private final ConcurrentHashMap<UUID, Instant> lastBroadcastByTrip = new ConcurrentHashMap<>();

    public TelemetryIngestionService(
            DriverAvailabilityPort driverAvailabilityPort,
            TripJdbcRepository tripRepo,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.tripRepo = tripRepo;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public void ingestTelemetry(
            UUID driverId,
            double lat,
            double lng,
            Double heading,
            Double speedKmh,
            Double accuracyMeters,
            Instant recordedAt
    ) {
        if (!driverAvailabilityPort.isOnlineVerified(driverId)) {
            return;
        }
        if (accuracyMeters != null && accuracyMeters > MAX_ACCURACY_METERS) {
            log.debug("Ignoring low-accuracy telemetry for driver {}: {}m", driverId, accuracyMeters);
            return;
        }
        if (speedKmh != null && (speedKmh < 0.0 || speedKmh > MAX_SPEED_KMH)) {
            log.debug("Ignoring unrealistic speed telemetry for driver {}: {} km/h", driverId, speedKmh);
            return;
        }

        GeoPoint point = new GeoPoint(lat, lng).requireWithinBishkek();
        driverAvailabilityPort.updateLocation(driverId, point, heading, speedKmh);

        Optional<UUID> activeTripIdOpt = tripRepo.findActiveTripIdForUser(driverId);
        if (activeTripIdOpt.isEmpty()) {
            return;
        }

        UUID tripId = activeTripIdOpt.get();
        TripJdbcRepository.TripRow trip = tripRepo.findTripByIdForUpdate(tripId).orElse(null);
        if (trip == null || !driverId.equals(trip.driverId()) || trip.status().isTerminal()) {
            return;
        }

        Instant now = timeProvider.now();
        Instant effectiveRecordedAt = recordedAt != null ? recordedAt : now;
        int coveredMeters = trip.coveredDistanceMeters();

        if (trip.status() == TripStatus.IN_PROGRESS) {
            Optional<GeoPoint> prevOpt = tripRepo.findLastTelemetryPoint(tripId);
            int incrementMeters = 0;
            if (prevOpt.isPresent()) {
                int segment = tripRepo.computeSegmentMeters(prevOpt.get(), point);
                if (segment >= MIN_JITTER_METERS) {
                    incrementMeters = segment;
                }
            }
            int capMeters = Math.max(trip.plannedDistanceMeters(), (int) Math.round(trip.plannedDistanceMeters() * 1.5));
            coveredMeters = tripRepo.appendTelemetryAndAccumulateDistance(
                    tripId, driverId, point, heading, speedKmh, accuracyMeters,
                    effectiveRecordedAt, now, incrementMeters, capMeters
            );
        }

        RouteMetrics metrics = new RouteMetrics(trip.plannedDistanceMeters(), coveredMeters);
        boolean previousCancellationAllowed = new RouteMetrics(trip.plannedDistanceMeters(), trip.coveredDistanceMeters())
                .isCancellationAllowed();
        boolean cancellationAllowed = metrics.isCancellationAllowed();
        boolean thresholdCrossed = trip.status() == TripStatus.IN_PROGRESS
                && previousCancellationAllowed && !cancellationAllowed;

        if (shouldBroadcast(tripId, now, thresholdCrossed)) {
            int remainingEta = Math.max(30, (int) Math.round(
                    trip.plannedEtaSeconds() * Math.max(0.0, 1.0 - metrics.progressPercent() / 100.0)));
            eventPublisher.publishEvent(new TripDomainEvents.DriverLocationUpdatedEvent(
                    tripId,
                    trip.commuterId(),
                    driverId,
                    point.lat(),
                    point.lng(),
                    heading,
                    speedKmh,
                    remainingEta,
                    coveredMeters,
                    metrics.progressPercent(),
                    cancellationAllowed,
                    now
            ));
        }
    }

    @EventListener
    public void onTripStatusChanged(TripDomainEvents.TripStatusChangedEvent event) {
        if (event.status().isTerminal()) {
            lastBroadcastByTrip.remove(event.tripId());
        }
    }

    public void clearThrottle(UUID tripId) {
        lastBroadcastByTrip.remove(tripId);
    }

    private boolean shouldBroadcast(UUID tripId, Instant now, boolean force) {
        if (force) {
            lastBroadcastByTrip.put(tripId, now);
            return true;
        }
        Instant previous = lastBroadcastByTrip.get(tripId);
        if (previous == null || now.toEpochMilli() - previous.toEpochMilli() >= BROADCAST_THROTTLE_MS) {
            lastBroadcastByTrip.put(tripId, now);
            return true;
        }
        return false;
    }
}
