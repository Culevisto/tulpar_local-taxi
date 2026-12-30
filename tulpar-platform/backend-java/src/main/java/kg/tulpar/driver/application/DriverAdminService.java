package kg.tulpar.driver.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.driver.domain.DriverAdminPort;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.driver.infrastructure.persistence.DriverJdbcRepository;
import kg.tulpar.driver.infrastructure.persistence.DriverVehicleJdbcRepository;
import kg.tulpar.identity.domain.AuthTokenRevocationPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class DriverAdminService implements DriverAdminPort {

    private final DriverJdbcRepository profileRepo;
    private final DriverVehicleJdbcRepository vehicleRepo;
    private final AuthTokenRevocationPort tokenRevocationPort;
    private final DriverFinanceLookupPort financeLookupPort;

    public DriverAdminService(
            DriverJdbcRepository profileRepo,
            DriverVehicleJdbcRepository vehicleRepo,
            AuthTokenRevocationPort tokenRevocationPort,
            DriverFinanceLookupPort financeLookupPort
    ) {
        this.profileRepo = profileRepo;
        this.vehicleRepo = vehicleRepo;
        this.tokenRevocationPort = tokenRevocationPort;
        this.financeLookupPort = financeLookupPort;
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<DriverAdminSummary> listDrivers(
            DriverVerification status, Boolean womenVerified, String search, String cursor, Integer limit
    ) {
        CursorPage<DriverJdbcRepository.DriverRow> rows = profileRepo.listDrivers(
                status, womenVerified, search, cursor, limit);
        List<DriverAdminSummary> items = rows.items().stream()
                .map(r -> new DriverAdminSummary(
                        r.userId(), r.phone(), r.firstName(), r.lastName(), r.accountStatus(),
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
                r.accountStatus(),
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
                    "Driver must submit license and vehicle profile before verification.",
                    List.of(new kg.tulpar.common.domain.FieldValidationError(
                            row.licenseNumber() == null ? "licenseNumber" : "vehicle",
                            "INCOMPLETE_DRIVER_PROFILE",
                            "License and vehicle profile are required before verification."
                    ))
            );
        }
        profileRepo.applyVerificationDecision(
                driverId,
                DriverVerification.VERIFIED,
                null,
                womenVerified,
                false
        );
        vehicleRepo.updateVehicleApproval(driverId, approveVehicle);
        return getDriverDetail(driverId);
    }

    @Override
    @Transactional
    public DriverAdminDetail rejectDriver(UUID driverId, String reason) {
        String cleanReason = requireNonBlankReason(reason, "Rejection reason is mandatory.");
        requireDriverRow(driverId);
        profileRepo.applyVerificationDecision(driverId, DriverVerification.REJECTED, cleanReason, null, true);
        vehicleRepo.updateVehicleApproval(driverId, false);
        return getDriverDetail(driverId);
    }

    @Override
    @Transactional
    public DriverAdminDetail suspendDriver(UUID driverId, String reason) {
        String cleanReason = requireNonBlankReason(reason, "Suspension reason is mandatory.");
        requireDriverRow(driverId);
        profileRepo.applyVerificationDecision(driverId, DriverVerification.SUSPENDED, cleanReason, null, true);
        vehicleRepo.updateVehicleApproval(driverId, false);
        tokenRevocationPort.revokeAllForUser(driverId);
        return getDriverDetail(driverId);
    }

    @Override
    @Transactional
    public DriverAdminDetail setWomenVerified(UUID driverId, boolean womenVerified, String reason) {
        requireNonBlankReason(reason, "Reason is mandatory.");
        requireDriverRow(driverId);
        profileRepo.updateWomenVerified(driverId, womenVerified);
        return getDriverDetail(driverId);
    }

    private DriverJdbcRepository.DriverRow requireDriverRow(UUID driverId) {
        return profileRepo.findDriverById(driverId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Driver not found."));
    }

    private String requireNonBlankReason(String reason, String message) {
        if (reason == null || reason.isBlank()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, message);
        }
        return reason.trim();
    }
}
