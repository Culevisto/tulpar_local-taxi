package kg.tulpar.trip.application;

import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.TripQueryPort;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure read-only trip query port without assembler/payment/rating/sharing dependencies.
 */
@Service
@Primary
public class TripQueryService implements TripQueryPort {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final DriverDispatchQueryPort driverDispatchPort;

    public TripQueryService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            DriverDispatchQueryPort driverDispatchPort
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.telemetryRepo = telemetryRepo;
        this.driverDispatchPort = driverDispatchPort;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripAuthorizationSnapshot> findAuthorizationSnapshot(UUID tripId) {
        return tripRepo.findTripById(tripId).map(t -> new TripAuthorizationSnapshot(
                t.id(), t.commuterId(), t.driverId(), t.organizationId(),
                t.status(), t.orderType(), t.carClass(), t.paymentMethod(),
                t.lockedFareMinorUnits(), t.currency(),
                t.plannedDistanceMeters(), t.coveredDistanceMeters(), t.plannedEtaSeconds(),
                t.startedAt(), t.completedAt()
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PublicTrackSnapshot> findPublicTrackSnapshot(UUID tripId) {
        return tripRepo.findTripById(tripId).map(t -> {
            List<TripStopJdbcRepository.TripStopRow> stops = stopRepo.findStopsByTripId(tripId);
            DriverDispatchQueryPort.DriverSnapshot driver = t.driverId() == null ? null :
                    driverDispatchPort.getDriverSnapshot(t.driverId()).orElse(null);
            RouteMetrics metrics = new RouteMetrics(t.plannedDistanceMeters(), t.coveredDistanceMeters());
            boolean isTerminal = t.status().isTerminal();
            Integer remainingEta = TripEtaEstimator.estimateEtaSeconds(
                    t,
                    stops,
                    driver != null ? driver.lat() : null,
                    driver != null ? driver.lng() : null,
                    telemetryRepo
            );
            String pickupAddr = stops.isEmpty() ? null : stops.getFirst().address();
            String dropoffAddr = stops.isEmpty() ? null : stops.getLast().address();

            TripModels.TripVehicleView vehicleView = (driver == null || driver.vehicle() == null) ? null :
                    new TripModels.TripVehicleView(
                            driver.vehicle().make(),
                            driver.vehicle().model(),
                            driver.vehicle().color(),
                            driver.vehicle().plateNumber(),
                            driver.vehicle().carClass()
                    );
            TripModels.TripLocationView locationView =
                    (isTerminal || driver == null || driver.lat() == null || driver.lng() == null) ? null :
                            new TripModels.TripLocationView(
                                    driver.lat(), driver.lng(), driver.heading(),
                                    driver.speedKmh(), driver.locationUpdatedAt()
                            );

            return new PublicTrackSnapshot(
                    t.id(),
                    t.status(),
                    driver != null ? driver.firstName() : null,
                    vehicleView,
                    pickupAddr,
                    dropoffAddr,
                    locationView,
                    t.coveredDistanceMeters(),
                    t.plannedDistanceMeters(),
                    remainingEta,
                    metrics.progressPercent(),
                    isTerminal ? null : t.routePolyline(),
                    t.completedAt()
            );
        });
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isParticipantInTrip(UUID tripId, UUID userId) {
        return tripRepo.findTripById(tripId)
                .map(t -> userId.equals(t.commuterId()) || userId.equals(t.driverId()))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findActiveTripIdForUser(UUID userId) {
        return tripRepo.findActiveTripIdForUser(userId);
    }
}
