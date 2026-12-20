package kg.tulpar.driver.domain;

import kg.tulpar.common.domain.GeoPoint;

import java.util.UUID;

public interface DriverAvailabilityPort {

    void updateLocation(UUID driverId, GeoPoint point, Double heading, Double speedKmh);

    boolean isOnlineVerified(UUID driverId);

    boolean isVerifiedActive(UUID driverId);

    void forceOffline(UUID driverId);
}
