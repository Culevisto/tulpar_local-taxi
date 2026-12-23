package kg.tulpar.driver;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.application.DriverAdminService;
import kg.tulpar.driver.application.DriverDispatchAdapter;
import kg.tulpar.driver.application.DriverOnboardingService;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.application.GeoQueryService;
import kg.tulpar.geo.domain.EntryPointAdminPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Tag("integration")
class DriverAndGeoIT extends AbstractPostgisIT {

    @Autowired
    private DriverOnboardingService driverOnboardingService;

    @Autowired
    private DriverAdminService driverAdminService;

    @Autowired
    private DriverDispatchAdapter driverDispatchAdapter;

    @Autowired
    private EntryPointAdminPort entryPointAdminPort;

    @Autowired
    private GeoQueryService geoQueryService;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void entryPointsUsePostgisDistanceAndSoftDeleteHidesDeletedGates() {
        var gateNear = entryPointAdminPort.createEntryPoint(new EntryPointAdminPort.EntryPointUpsertCommand(
                "Ala-Too North Gate",
                "Ала-Тоо Түндүк дарбаза",
                "Chuy Ave 120",
                42.8765,
                74.6037,
                "1234#",
                "Stop near white barrier",
                "Ак шлагбаумдын жанына токтоңуз"
        ));
        var gateFar = entryPointAdminPort.createEntryPoint(new EntryPointAdminPort.EntryPointUpsertCommand(
                "Asanbay South Gate",
                "Асанбай Түштүк дарбаза",
                "Tokombaev St 10",
                42.8150,
                74.6180,
                null,
                null,
                null
        ));

        var nearbyKy = geoQueryService.nearbyEntryPoints(42.8764, 74.6036, 1500, "ky");
        assertThat(nearbyKy).isNotEmpty();
        assertThat(nearbyKy.getFirst().id()).isEqualTo(gateNear.id());
        assertThat(nearbyKy.getFirst().name()).isEqualTo("Ала-Тоо Түндүк дарбаза");

        entryPointAdminPort.softDeleteEntryPoint(gateNear.id());
        var afterDelete = geoQueryService.nearbyEntryPoints(42.8764, 74.6036, 1500, "en");
        assertThat(afterDelete).noneMatch(ep -> ep.id().equals(gateNear.id()));
        assertThat(gateFar.id()).isNotNull();
    }

    @Test
    void driverVerificationLifecycleAndSpatialCandidateLookupWorkEndToEnd() {
        UUID femaleDriverId = insertUser("+996700881122", UserRole.DRIVER, "Ainura", Gender.FEMALE);
        UUID maleDriverId = insertUser("+996700881133", UserRole.DRIVER, "Bakyt", Gender.MALE);

        driverOnboardingService.upsertMyProfile(femaleDriverId, "KG-F001", "Toyota", "Camry", 2021, "White", "01KG 777 FFF", CarClass.COMFORT);
        driverOnboardingService.upsertMyProfile(maleDriverId, "KG-M001", "Hyundai", "Sonata", 2020, "Black", "01KG 888 MMM", CarClass.COMFORT);

        // Unverified driver cannot go online
        assertThatThrownBy(() -> driverOnboardingService.setAvailability(femaleDriverId, true, 42.8746, 74.5698))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.DRIVER_NOT_VERIFIED);

        driverAdminService.verifyDriver(femaleDriverId, true, true, "Women verified in office");
        driverAdminService.verifyDriver(maleDriverId, true, false, "Docs verified");

        // Male driver placed closer to pickup; female driver slightly farther
        driverOnboardingService.setAvailability(maleDriverId, true, 42.8750, 74.5700);
        driverOnboardingService.setAvailability(femaleDriverId, true, 42.8780, 74.5730);

        GeoPoint pickup = new GeoPoint(42.8749, 74.5699);
        Optional<DriverDispatchQueryPort.CandidateDriver> standardCandidate = driverDispatchAdapter.findNearestCandidate(
                pickup, CarClass.COMFORT, false, Set.of(), 5000);
        assertThat(standardCandidate).isPresent();
        assertThat(standardCandidate.get().driverId()).isEqualTo(maleDriverId);

        Optional<DriverDispatchQueryPort.CandidateDriver> womenCandidate = driverDispatchAdapter.findNearestCandidate(
                pickup, CarClass.COMFORT, true, Set.of(), 5000);
        assertThat(womenCandidate).isPresent();
        assertThat(womenCandidate.get().driverId()).isEqualTo(femaleDriverId);

        driverAdminService.suspendDriver(femaleDriverId, "Test suspension");
        assertThat(driverDispatchAdapter.isOnlineVerified(femaleDriverId)).isFalse();
    }

    private UUID insertUser(String phone, UserRole role, String firstName, Gender gender) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO users (id, phone, role, first_name, last_name, gender, status, preferred_locale)
                VALUES (:id, :phone, :role, :firstName, 'Test', :gender, 'ACTIVE', 'en')
                """)
                .param("id", id)
                .param("phone", phone)
                .param("role", role.name())
                .param("firstName", firstName)
                .param("gender", gender.name())
                .update();
        return id;
    }
}
