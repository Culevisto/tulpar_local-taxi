package kg.tulpar.trip.application;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;

import java.util.List;

/**
 * Computes honest ETA seconds for both pre-pickup approach and in-progress trip legs using PostGIS distance.
 */
final class TripEtaEstimator {

    private static final double ROAD_DISTANCE_FACTOR = 1.35;
    private static final double CITY_SPEED_MPS = 8.0;
    private static final int MIN_PICKUP_ETA_SECONDS = 60;
    private static final int MIN_IN_PROGRESS_ETA_SECONDS = 30;

    private TripEtaEstimator() {
    }

    static Integer estimateEtaSeconds(
            TripJdbcRepository.TripRow trip,
            List<TripStopJdbcRepository.TripStopRow> stops,
            Double driverLat,
            Double driverLng,
            TripTelemetryJdbcRepository telemetryRepo
    ) {
        TripStatus status = trip.status();
        if (status.isTerminal() || status == TripStatus.DRIVER_ARRIVED) {
            return 0;
        }
        if (status == TripStatus.IN_PROGRESS) {
            RouteMetrics metrics = new RouteMetrics(trip.plannedDistanceMeters(), trip.coveredDistanceMeters());
            return Math.max(MIN_IN_PROGRESS_ETA_SECONDS,
                    (int) Math.round(trip.plannedEtaSeconds() * Math.max(0.0, 1.0 - metrics.progressPercent() / 100.0)));
        }
        if (status == TripStatus.DRIVER_ASSIGNED || status == TripStatus.DRIVER_EN_ROUTE) {
            if (driverLat == null || driverLng == null || stops.isEmpty()) {
                return null;
            }
            TripStopJdbcRepository.TripStopRow pickup = stops.getFirst();
            int straightMeters = telemetryRepo.computeSegmentMeters(
                    new GeoPoint(driverLat, driverLng),
                    new GeoPoint(pickup.lat(), pickup.lng())
            );
            return estimatePickupEtaFromMeters(straightMeters);
        }
        return null;
    }

    static int estimatePickupEtaFromMeters(int straightLineMeters) {
        double roadMeters = Math.max(0, straightLineMeters) * ROAD_DISTANCE_FACTOR;
        return Math.max(MIN_PICKUP_ETA_SECONDS, (int) Math.round(roadMeters / CITY_SPEED_MPS));
    }
}
