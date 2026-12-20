package kg.tulpar.driver.application;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.driver.infrastructure.persistence.DriverDispatchJdbcRepository;
import kg.tulpar.driver.infrastructure.persistence.DriverJdbcRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class DriverDispatchAdapter implements DriverDispatchQueryPort, DriverAvailabilityPort {

    private final DriverJdbcRepository profileRepo;
    private final DriverDispatchJdbcRepository dispatchRepo;

    public DriverDispatchAdapter(
            DriverJdbcRepository profileRepo,
            DriverDispatchJdbcRepository dispatchRepo
    ) {
        this.profileRepo = profileRepo;
        this.dispatchRepo = dispatchRepo;
    }

    @Override
    @Transactional
    public void updateLocation(UUID driverId, GeoPoint point, Double heading, Double speedKmh) {
        profileRepo.updateLocation(driverId, point, heading, speedKmh);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isOnlineVerified(UUID driverId) {
        return profileRepo.findDriverById(driverId)
                .map(r -> r.accountStatus() == AccountStatus.ACTIVE
                        && r.online()
                        && r.verificationStatus() == DriverVerification.VERIFIED)
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isVerifiedActive(UUID driverId) {
        return profileRepo.findDriverById(driverId)
                .map(r -> r.accountStatus() == AccountStatus.ACTIVE
                        && r.verificationStatus() == DriverVerification.VERIFIED)
                .orElse(false);
    }

    @Override
    @Transactional
    public void forceOffline(UUID driverId) {
        profileRepo.setAvailability(driverId, false, null);
    }

    @Override
    @Transactional(readOnly = true)
    public int countNearbyVerifiedOnlineDrivers(GeoPoint pickup, CarClass carClass, boolean womenOnly, int radiusMeters) {
        return dispatchRepo.countNearbyVerifiedOnlineDrivers(pickup, carClass, womenOnly, radiusMeters);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<CarClass, Integer> countNearbyVerifiedOnlineDriversByClass(
            GeoPoint pickup,
            boolean womenOnly,
            int radiusMeters
    ) {
        return dispatchRepo.countNearbyVerifiedOnlineDriversByClass(pickup, womenOnly, radiusMeters);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CandidateDriver> findNearestCandidate(
            GeoPoint pickup,
            CarClass carClass,
            boolean womenOnly,
            Set<UUID> excludedDriverIds,
            int radiusMeters
    ) {
        return dispatchRepo.findNearestCandidate(pickup, carClass, womenOnly, excludedDriverIds, radiusMeters);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DriverSnapshot> getDriverSnapshot(UUID driverId) {
        return profileRepo.findDriverById(driverId).map(r -> new DriverSnapshot(
                r.userId(),
                r.firstName(),
                r.phone(),
                r.ratingAverage(),
                r.womenVerified(),
                r.toVehicleSnapshot(),
                r.lat(),
                r.lng(),
                r.heading(),
                r.speedKmh(),
                r.locationUpdatedAt()
        ));
    }
}
