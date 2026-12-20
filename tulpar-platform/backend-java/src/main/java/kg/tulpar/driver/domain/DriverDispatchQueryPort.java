package kg.tulpar.driver.domain;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.enums.CarClass;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface DriverDispatchQueryPort {

    record CandidateDriver(
            UUID driverId,
            int distanceMeters
    ) {
    }

    record VehicleSnapshot(
            UUID id,
            String make,
            String model,
            int year,
            String color,
            String plateNumber,
            CarClass carClass,
            boolean approved
    ) {
    }

    record DriverSnapshot(
            UUID id,
            String firstName,
            String phone,
            double ratingAverage,
            boolean womenVerified,
            VehicleSnapshot vehicle,
            Double lat,
            Double lng,
            Double heading,
            Double speedKmh,
            Instant locationUpdatedAt
    ) {
    }

    int countNearbyVerifiedOnlineDrivers(GeoPoint pickup, CarClass carClass, boolean womenOnly, int radiusMeters);

    Map<CarClass, Integer> countNearbyVerifiedOnlineDriversByClass(
            GeoPoint pickup,
            boolean womenOnly,
            int radiusMeters
    );

    Optional<CandidateDriver> findNearestCandidate(
            GeoPoint pickup,
            CarClass carClass,
            boolean womenOnly,
            Set<UUID> excludedDriverIds,
            int radiusMeters
    );

    Optional<DriverSnapshot> getDriverSnapshot(UUID driverId);
}
