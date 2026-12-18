package kg.tulpar.driver.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.domain.DriverAdminPort;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.driver.infrastructure.persistence.DriverJdbcRepository;
import kg.tulpar.identity.domain.AuthTokenRevocationPort;
import kg.tulpar.identity.domain.UserQueryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class DriverService implements
        DriverDispatchQueryPort,
        DriverAvailabilityPort,
        DriverAdminPort {

    public record DriverProfileView(
            UUID driverId,
            DriverVerification verificationStatus,
            String rejectionReason,
            boolean online,
            boolean womenVerified,
            String licenseNumber,
            double ratingAverage,
            int ratingCount,
            long commissionBalanceMinorUnits,
            String currency,
            VehicleSnapshot vehicle
    ) {
    }

    public record AvailabilityView(boolean online, Instant updatedAt) {
    }

    private final DriverJdbcRepository driverRepo;
    private final UserQueryPort userQueryPort;
    private final AuthTokenRevocationPort tokenRevocationPort;
    private final DriverFinanceLookupPort financeLookupPort;

    public DriverService(
            DriverJdbcRepository driverRepo,
            UserQueryPort userQueryPort,
            AuthTokenRevocationPort tokenRevocationPort,
            DriverFinanceLookupPort financeLookupPort
    ) {
        this.driverRepo = driverRepo;
        this.userQueryPort = userQueryPort;
        this.tokenRevocationPort = tokenRevocationPort;
        this.financeLookupPort = financeLookupPort;
    }

    @Transactional(readOnly = true)
    public DriverProfileView getMyProfile(UUID driverId) {
        DriverJdbcRepository.DriverRow row = requireDriverRow(driverId);
        return toProfileView(row);
    }

    @Transactional
    public DriverProfileView upsertMyProfile(
            UUID driverId,
            String licenseNumber,
            String make,
            String model,
            int year,
            String color,
            String plateNumber,
            CarClass carClass
    ) {
        requireDriverRole(driverId);
        if (driverRepo.existsVehicleByPlateForOtherDriver(plateNumber, driverId)) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Vehicle plate number is already registered to another driver.",
                    List.of(new FieldValidationError("vehicle.plateNumber", "DUPLICATE_PLATE", "Plate number already in use"))
            );
        }
        driverRepo.upsertProfileAndVehicle(driverId, licenseNumber, make, model, year, color, plateNumber, carClass);
        return toProfileView(requireDriverRow(driverId));
    }

    @Transactional
    public AvailabilityView setAvailability(UUID driverId, boolean online, Double lat, Double lng) {
        DriverJdbcRepository.DriverRow row = requireDriverRow(driverId);
        if (online) {
            boolean approvedVehicle = row.toVehicleSnapshot() != null && row.toVehicleSnapshot().approved();
            if (row.verificationStatus() != DriverVerification.VERIFIED || !approvedVehicle) {
                throw new TulparException(
                        ErrorCode.DRIVER_NOT_VERIFIED,
                        "Driver must be VERIFIED with an approved vehicle before going online."
                );
            }
        }
        GeoPoint point = (lat != null && lng != null) ? new GeoPoint(lat, lng).requireWithinBishkek() : null;
        if (online && point == null && row.lat() == null) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Initial lat and lng within Bishkek are required when going online."
            );
        }
        Instant updatedAt = driverRepo.setAvailability(driverId, online, point);
        return new AvailabilityView(online, updatedAt);
    }

    @Override
    @Transactional
    public void updateLocation(UUID driverId, GeoPoint point, Double heading, Double speedKmh) {
        driverRepo.updateLocation(driverId, point, heading, speedKmh);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isOnlineVerified(UUID driverId) {
        return driverRepo.findDriverById(driverId)
                .map(r -> r.online() && r.verificationStatus() == DriverVerification.VERIFIED)
                .orElse(false);
    }

    @Override
    @Transactional
    public void forceOffline(UUID driverId) {
        driverRepo.setAvailability(driverId, false, null);
    }

    @Override
    @Transactional(readOnly = true)
    public int countNearbyVerifiedOnlineDrivers(GeoPoint pickup, CarClass carClass, boolean womenOnly, int radiusMeters) {
        return driverRepo.countNearbyVerifiedOnlineDrivers(pickup, carClass, womenOnly, radiusMeters);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CandidateDriver> findNearestCandidate(
            GeoPoint pickup, CarClass carClass, boolean womenOnly, Set<UUID> excludedDriverIds, int radiusMeters
    ) {
        return driverRepo.findNearestCandidate(pickup, carClass, womenOnly, excludedDriverIds, radiusMeters);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DriverSnapshot> getDriverSnapshot(UUID driverId) {
        return driverRepo.findDriverById(driverId).map(r -> new DriverSnapshot(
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

    @Override
    @Transactional(readOnly = true)
    public CursorPage<DriverAdminSummary> listDrivers(
            DriverVerification status, Boolean womenVerified, String search, String cursor, Integer limit
    ) {
        CursorPage<DriverJdbcRepository.DriverRow> rows = driverRepo.listDrivers(
                status, womenVerified, search, cursor, limit);
        List<DriverAdminSummary> items = rows.items().stream()
                .map(r -> new DriverAdminSummary(
                        r.userId(), r.phone(), r.firstName(), r.lastName(),
                        r.verificationStatus(), r.online(), r.womenVerified(),
                        r.ratingAverage(), r.ratingCount(), r.toVehicleSnapshot(), r.createdAt()
                ))
                .toList();
        return new CursorPage<>(items, rows.pageInfo());
    }

    @Override
    @Transactional(readOnly = true)
    public DriverAdminDetail getDriverDetail(UUID driverId) {
        DriverJdbcRepository.DriverRow r = requireDriverRow(driverId);
        return new DriverAdminDetail(
                r.userId(),
                r.phone(),
                r.firstName(),
                r.lastName(),
                r.verificationStatus(),
                r.rejectionReason(),
                r.online(),
                r.womenVerified(),
                r.licenseNumber(),
                r.ratingAverage(),
                r.ratingCount(),
                financeLookupPort.currentBalanceMinorUnits(driverId),
                Money.CURRENCY_KGS,
                r.toVehicleSnapshot(),
                financeLookupPort.recentLedgerEntries(driverId, 20),
                r.createdAt()
        );
    }

    @Override
    @Transactional
    public DriverAdminDetail verifyDriver(UUID driverId, boolean approveVehicle, Boolean womenVerified, String note) {
        DriverJdbcRepository.DriverRow row = requireDriverRow(driverId);
        if (row.toVehicleSnapshot() == null || row.licenseNumber() == null) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Driver must submit license and vehicle profile before verification."
            );
        }
        driverRepo.applyVerificationDecision(
                driverId,
                DriverVerification.VERIFIED,
                null,
                approveVehicle,
                womenVerified,
                false
        );
        return getDriverDetail(driverId);
    }

    @Override
    @Transactional
    public DriverAdminDetail rejectDriver(UUID driverId, String reason) {
        requireDriverRow(driverId);
        driverRepo.applyVerificationDecision(driverId, DriverVerification.REJECTED, reason.trim(), false, null, true);
        return getDriverDetail(driverId);
    }

    @Override
    @Transactional
    public DriverAdminDetail suspendDriver(UUID driverId, String reason) {
        requireDriverRow(driverId);
        driverRepo.applyVerificationDecision(driverId, DriverVerification.SUSPENDED, reason.trim(), false, null, true);
        tokenRevocationPort.revokeAllForUser(driverId);
        return getDriverDetail(driverId);
    }

    @Override
    @Transactional
    public DriverAdminDetail setWomenVerified(UUID driverId, boolean womenVerified, String reason) {
        requireDriverRow(driverId);
        driverRepo.updateWomenVerified(driverId, womenVerified);
        return getDriverDetail(driverId);
    }

    private DriverJdbcRepository.DriverRow requireDriverRow(UUID driverId) {
        return driverRepo.findDriverById(driverId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Driver not found."));
    }

    private void requireDriverRole(UUID userId) {
        var user = userQueryPort.findById(userId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "User not found."));
        if (user.role() != UserRole.DRIVER) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only DRIVER accounts can manage driver profiles.");
        }
    }

    private DriverProfileView toProfileView(DriverJdbcRepository.DriverRow row) {
        return new DriverProfileView(
                row.userId(),
                row.verificationStatus(),
                row.rejectionReason(),
                row.online(),
                row.womenVerified(),
                row.licenseNumber(),
                row.ratingAverage(),
                row.ratingCount(),
                financeLookupPort.currentBalanceMinorUnits(row.userId()),
                Money.CURRENCY_KGS,
                row.toVehicleSnapshot()
        );
    }
}
