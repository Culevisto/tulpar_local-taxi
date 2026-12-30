package kg.tulpar.trip.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class TelemetryIngestionService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryIngestionService.class);
    private static final double MAX_ACCURACY_METERS = 100.0;
    private static final double MAX_SPEED_KMH = 160.0;
    private static final int MIN_JITTER_METERS = 3;
    private static final long BROADCAST_THROTTLE_MS = 1000L;
    private static final long MAX_PAST_SKEW_SECONDS = 300L;
    private static final long MAX_FUTURE_SKEW_SECONDS = 30L;

    private final DriverAvailabilityPort driverAvailabilityPort;
    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;
    private final Cache<UUID, Instant> lastBroadcastByTrip = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(15))
            .maximumSize(10_000)
            .build();

    public TelemetryIngestionService(
            DriverAvailabilityPort driverAvailabilityPort,
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.telemetryRepo = telemetryRepo;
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

        // Acquire trips row lock BEFORE updating driver_profiles to keep lock order trips -> driver_profiles.
        Optional<TripJdbcRepository.TripRow> lockedTripOpt = tripRepo.findActiveTripForDriverForUpdate(driverId);
        driverAvailabilityPort.updateLocation(driverId, point, heading, speedKmh);

        if (lockedTripOpt.isEmpty()) {
            return;
        }
        TripJdbcRepository.TripRow trip = lockedTripOpt.get();
        if (!driverId.equals(trip.driverId()) || trip.status().isTerminal()) {
            return;
        }

        Instant now = timeProvider.now();
        Instant effectiveRecordedAt = clampRecordedAt(recordedAt, now);
        UUID tripId = trip.id();
        int coveredMeters = trip.coveredDistanceMeters();

        if (trip.status() == TripStatus.IN_PROGRESS) {
            Optional<GeoPoint> prevOpt = telemetryRepo.findLastTelemetryPoint(tripId);
            int incrementMeters = 0;
            if (prevOpt.isPresent()) {
                int segment = telemetryRepo.computeSegmentMeters(prevOpt.get(), point);
                if (segment >= MIN_JITTER_METERS) {
                    incrementMeters = segment;
                }
            }
            int capMeters = Math.max(trip.plannedDistanceMeters(), (int) Math.round(trip.plannedDistanceMeters() * 1.5));
            coveredMeters = telemetryRepo.appendTelemetryAndAccumulateDistance(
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
            int remainingEta;
            if (trip.status() == TripStatus.IN_PROGRESS) {
                remainingEta = Math.max(30, (int) Math.round(
                        trip.plannedEtaSeconds() * Math.max(0.0, 1.0 - metrics.progressPercent() / 100.0)));
            } else if (trip.status() == TripStatus.DRIVER_ARRIVED) {
                remainingEta = 0;
            } else {
                var stops = stopRepo.findStopsByTripId(tripId);
                Integer pickupEta = TripEtaEstimator.estimateEtaSeconds(
                        trip, stops, point.lat(), point.lng(), telemetryRepo);
                remainingEta = pickupEta != null ? pickupEta : 0;
            }
            eventPublisher.publishEvent(new TripDomainEvents.DriverLocationUpdatedEvent(
                    tripId,
                    trip.commuterId(),
                    driverId,
                    trip.status(),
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

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripStatusChanged(TripDomainEvents.TripStatusChangedEvent event) {
        if (event.status().isTerminal()) {
            lastBroadcastByTrip.invalidate(event.tripId());
        }
    }

    public void clearThrottle(UUID tripId) {
        lastBroadcastByTrip.invalidate(tripId);
    }

    private Instant clampRecordedAt(Instant recordedAt, Instant now) {
        if (recordedAt == null) {
            return now;
        }
        Instant minAllowed = now.minusSeconds(MAX_PAST_SKEW_SECONDS);
        Instant maxAllowed = now.plusSeconds(MAX_FUTURE_SKEW_SECONDS);
        if (recordedAt.isBefore(minAllowed)) {
            return minAllowed;
        }
        if (recordedAt.isAfter(maxAllowed)) {
            return now;
        }
        return recordedAt;
    }

    private boolean shouldBroadcast(UUID tripId, Instant now, boolean force) {
        if (force) {
            lastBroadcastByTrip.put(tripId, now);
            return true;
        }
        Instant prev = lastBroadcastByTrip.getIfPresent(tripId);
        if (prev == null || now.toEpochMilli() - prev.toEpochMilli() >= BROADCAST_THROTTLE_MS) {
            lastBroadcastByTrip.put(tripId, now);
            return true;
        }
        return false;
    }
}
