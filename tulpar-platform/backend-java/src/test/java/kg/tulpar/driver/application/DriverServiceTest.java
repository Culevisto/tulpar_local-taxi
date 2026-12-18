package kg.tulpar.driver.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.driver.infrastructure.persistence.DriverJdbcRepository;
import kg.tulpar.identity.domain.AuthTokenRevocationPort;
import kg.tulpar.identity.domain.UserQueryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DriverServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");

    @Mock
    private DriverJdbcRepository driverRepo;

    @Mock
    private UserQueryPort userQueryPort;

    @Mock
    private AuthTokenRevocationPort tokenRevocationPort;

    @Mock
    private DriverFinanceLookupPort financeLookupPort;

    @InjectMocks
    private DriverService driverService;

    @Test
    void upsertMyProfileRejectsNonDriverAndDuplicatePlate() {
        UUID commuterId = UUID.randomUUID();
        when(userQueryPort.findById(commuterId)).thenReturn(Optional.of(user(commuterId, UserRole.COMMUTER)));

        assertThatThrownBy(() -> driverService.upsertMyProfile(
                commuterId, "KG-1", "Toyota", "Camry", 2020, "White", "01KG 100 AAA", CarClass.COMFORT))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        UUID driverId = UUID.randomUUID();
        when(userQueryPort.findById(driverId)).thenReturn(Optional.of(user(driverId, UserRole.DRIVER)));
        when(driverRepo.existsVehicleByPlateForOtherDriver("01KG 100 AAA", driverId)).thenReturn(true);

        assertThatThrownBy(() -> driverService.upsertMyProfile(
                driverId, "KG-1", "Toyota", "Camry", 2020, "White", "01KG 100 AAA", CarClass.COMFORT))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void setAvailabilityRequiresVerifiedApprovedDriverAndBishkekCoordinates() {
        UUID driverId = UUID.randomUUID();
        when(driverRepo.findDriverById(driverId)).thenReturn(Optional.of(
                row(driverId, DriverVerification.PENDING_VERIFICATION, false, false, null, null)));

        assertThatThrownBy(() -> driverService.setAvailability(driverId, true, 42.8746, 74.5698))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.DRIVER_NOT_VERIFIED);

        when(driverRepo.findDriverById(driverId)).thenReturn(Optional.of(
                row(driverId, DriverVerification.VERIFIED, true, false, null, null)));

        assertThatThrownBy(() -> driverService.setAvailability(driverId, true, null, null))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        when(driverRepo.setAvailability(org.mockito.ArgumentMatchers.eq(driverId),
                org.mockito.ArgumentMatchers.eq(true), org.mockito.ArgumentMatchers.any()))
                .thenReturn(NOW);

        DriverService.AvailabilityView view = driverService.setAvailability(driverId, true, 42.8746, 74.5698);
        assertThat(view.online()).isTrue();
    }

    @Test
    void suspendDriverForcesOfflineAndRevokesTokens() {
        UUID driverId = UUID.randomUUID();
        DriverJdbcRepository.DriverRow suspendedRow = row(
                driverId, DriverVerification.SUSPENDED, false, false, 42.8746, 74.5698);
        when(driverRepo.findDriverById(driverId)).thenReturn(Optional.of(suspendedRow));
        when(financeLookupPort.currentBalanceMinorUnits(driverId)).thenReturn(-3000L);
        when(financeLookupPort.recentLedgerEntries(driverId, 20)).thenReturn(List.of());

        var detail = driverService.suspendDriver(driverId, "Safety complaint #412");

        verify(driverRepo).applyVerificationDecision(
                driverId, DriverVerification.SUSPENDED, "Safety complaint #412", false, null, true);
        verify(tokenRevocationPort).revokeAllForUser(driverId);
        assertThat(detail.verificationStatus()).isEqualTo(DriverVerification.SUSPENDED);
        assertThat(detail.commissionBalanceMinorUnits()).isEqualTo(-3000L);
    }

    private UserQueryPort.UserSnapshot user(UUID id, UserRole role) {
        return new UserQueryPort.UserSnapshot(
                id, "+996700111222", role, "Timur", "Bekov", Gender.MALE, AccountStatus.ACTIVE, "en", 5.0, 0);
    }

    private DriverJdbcRepository.DriverRow row(
            UUID driverId,
            DriverVerification status,
            boolean vehicleApproved,
            boolean womenVerified,
            Double lat,
            Double lng
    ) {
        return new DriverJdbcRepository.DriverRow(
                driverId, "+996700111222", "Timur", "Bekov", 49, 10,
                status, null, "KG-12345678", womenVerified, false,
                lat, lng, 90.0, 0.0, NOW, NOW,
                UUID.randomUUID(), "Toyota", "Camry", 2020, "White", "01KG 482 ABC",
                CarClass.COMFORT, vehicleApproved
        );
    }
}
