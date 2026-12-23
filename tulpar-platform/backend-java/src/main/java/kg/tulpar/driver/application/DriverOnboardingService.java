package kg.tulpar.driver.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.driver.infrastructure.persistence.DriverJdbcRepository;
import kg.tulpar.driver.infrastructure.persistence.DriverVehicleJdbcRepository;
import kg.tulpar.identity.domain.UserQueryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class DriverOnboardingService {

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
            DriverDispatchQueryPort.VehicleSnapshot vehicle
    ) {
    }

    public record AvailabilityView(boolean online, Instant updatedAt) {
    }

    private final DriverJdbcRepository profileRepo;
    private final DriverVehicleJdbcRepository vehicleRepo;
    private final UserQueryPort userQueryPort;
    private final DriverFinanceLookupPort financeLookupPort;
    private final TimeProvider timeProvider;

    public DriverOnboardingService(
            DriverJdbcRepository profileRepo,
            DriverVehicleJdbcRepository vehicleRepo,
            UserQueryPort userQueryPort,
            DriverFinanceLookupPort financeLookupPort,
            TimeProvider timeProvider
    ) {
        this.profileRepo = profileRepo;
        this.vehicleRepo = vehicleRepo;
        this.userQueryPort = userQueryPort;
        this.financeLookupPort = financeLookupPort;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public DriverProfileView getMyProfile(UUID driverId) {
        return toProfileView(requireDriverRow(driverId));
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
        profileRepo.findDriverById(driverId).ifPresent(existing -> {
            if (existing.verificationStatus() == DriverVerification.SUSPENDED) {
                throw new TulparException(
                        ErrorCode.FORBIDDEN,
                        "Suspended driver accounts cannot resubmit profile details."
                );
            }
        });
        if (vehicleRepo.existsVehicleByPlateForOtherDriver(plateNumber, driverId)) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Vehicle plate number is already registered to another driver.",
                    List.of(new FieldValidationError("vehicle.plateNumber", "DUPLICATE_PLATE", "Plate number already in use"))
            );
        }
        Instant now = timeProvider.now();
        profileRepo.upsertProfile(driverId, licenseNumber, now);
        vehicleRepo.upsertVehicle(driverId, make, model, year, color, plateNumber, carClass, now);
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
        Instant updatedAt = profileRepo.setAvailability(driverId, online, point);
        return new AvailabilityView(online, updatedAt);
    }

    private DriverJdbcRepository.DriverRow requireDriverRow(UUID driverId) {
        return profileRepo.findDriverById(driverId)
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
