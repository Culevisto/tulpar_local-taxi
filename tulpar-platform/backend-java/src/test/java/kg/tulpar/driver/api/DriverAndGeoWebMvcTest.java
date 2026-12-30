package kg.tulpar.driver.api;

import kg.tulpar.admin.api.AdminDriverController;
import kg.tulpar.admin.api.AdminEntryPointController;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.driver.application.DriverOnboardingService;
import kg.tulpar.admin.application.AdminDriverModerationService;
import kg.tulpar.admin.application.AdminEntryPointService;
import kg.tulpar.driver.domain.DriverAdminPort;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.api.GeoController;
import kg.tulpar.geo.application.GeoQueryService;
import kg.tulpar.geo.application.TrafficTileService;
import kg.tulpar.geo.domain.EntryPointAdminPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.geo.domain.GeocodingPort;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.ProblemDetailResponseWriter;
import kg.tulpar.identity.infrastructure.security.SecurityConfig;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        DriverController.class,
        AdminDriverController.class,
        GeoController.class,
        AdminEntryPointController.class
})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        DriverAndGeoWebMvcTest.MockSecurityConfig.class
})
@TestPropertySource(properties = {
        "tulpar.ml-service-url=http://localhost:8000",
        "tulpar.public-track-base-url=https://tulpar.kg/track",
        "tulpar.security.jwt-secret=test-rbac-secret-key-at-least-32-chars",
        "tulpar.security.access-token-ttl-seconds=900",
        "tulpar.security.refresh-token-ttl-days=30",
        "tulpar.security.otp-pepper=test-pepper",
        "tulpar.security.client-cors-origins=http://localhost:5173",
        "tulpar.security.crm-cors-origins=http://localhost:5174"
})
class DriverAndGeoWebMvcTest {

    @TestConfiguration
    @EnableConfigurationProperties(TulparProperties.class)
    static class MockSecurityConfig {
        @Bean
        SubjectStatusValidator testSubjectStatusValidator() {
            return new SubjectStatusValidator() {
                @Override
                public boolean supports(String audience) {
                    return true;
                }

                @Override
                public void validateActive(UUID subjectId, UserRole role) {
                    // Always active in controller slice tests.
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private DriverOnboardingService driverOnboardingService;

    @MockitoBean
    private AdminDriverModerationService adminDriverModerationService;

    @MockitoBean
    private GeoQueryService geoQueryService;

    @MockitoBean
    private TrafficTileService trafficTileService;

    @MockitoBean
    private EntryPointQueryPort entryPointPort;

    @MockitoBean
    private AdminEntryPointService adminEntryPointService;

    @Test
    void enforcesRoleMatrixAcrossDriverGeoAndCrmDriverEndpoints() throws Exception {
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();

        String commuterJwt = jwtTokenService.issueAccessToken(commuterId, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        String driverJwt = jwtTokenService.issueAccessToken(driverId, UserRole.DRIVER, JwtTokenService.AUDIENCE_CLIENT).token();
        String managerJwt = jwtTokenService.issueAccessToken(managerId, UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        String driverWrongAudience = jwtTokenService.issueAccessToken(driverId, UserRole.DRIVER, JwtTokenService.AUDIENCE_CRM).token();

        // COMMUTER cannot read /drivers/me
        mockMvc.perform(get("/api/v1/drivers/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // DRIVER cannot access /admin/drivers (MANAGER/ADMIN only)
        mockMvc.perform(get("/api/v1/admin/drivers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // Wrong audience on /drivers/me is rejected with UNAUTHORIZED or FORBIDDEN
        mockMvc.perform(get("/api/v1/drivers/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverWrongAudience))
                .andExpect(status().is4xxClientError());

        // COMMUTER can search geocoding with Accept-Language: ky
        when(geoQueryService.search("Асанбай", null, null, null, "ky"))
                .thenReturn(List.of(new GeocodingPort.PlaceSuggestion(
                        "p1", "Асанбай", "Токомбаев көч.", 42.815, 74.618, List.of())));
        mockMvc.perform(get("/api/v1/geo/search")
                        .param("q", "Асанбай")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "ky")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("Асанбай"));

        // DRIVER can PUT /drivers/me/profile
        var profileView = new DriverOnboardingService.DriverProfileView(
                driverId, DriverVerification.PENDING_VERIFICATION, null, false, false,
                "KG-12345678", 5.0, 0, 0L, "KGS",
                new DriverDispatchQueryPort.VehicleSnapshot(
                        UUID.randomUUID(), "Toyota", "Camry", 2020, "White", "01KG 482 ABC",
                        CarClass.COMFORT, false));
        when(driverOnboardingService.upsertMyProfile(
                eq(driverId), eq("KG-12345678"), eq("Toyota"), eq("Camry"),
                eq(2020), eq("White"), eq("01KG 482 ABC"), eq(CarClass.COMFORT)))
                .thenReturn(profileView);

        mockMvc.perform(put("/api/v1/drivers/me/profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "licenseNumber": "KG-12345678",
                                  "vehicle": {
                                    "make": "Toyota",
                                    "model": "Camry",
                                    "year": 2020,
                                    "color": "White",
                                    "plateNumber": "01KG 482 ABC",
                                    "carClass": "COMFORT"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("PENDING_VERIFICATION"))
                .andExpect(jsonPath("$.vehicle.carClass").value("COMFORT"));

        // MANAGER can list and verify drivers
        when(adminDriverModerationService.listDrivers(any(), any(), any(), any(), any()))
                .thenReturn(new CursorPage<>(List.of(), new PageInfo(null, false, 20)));
        mockMvc.perform(get("/api/v1/admin/drivers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(status().isOk());

        var detail = new DriverAdminPort.DriverAdminDetail(
                driverId, "+996700111222", "Timur", "Bekov",
                kg.tulpar.common.domain.enums.AccountStatus.ACTIVE, DriverVerification.VERIFIED,
                null, false, true, "KG-12345678", 5.0, 0, 0L, "KGS",
                profileView.vehicle(), List.of(), Instant.now());
        when(adminDriverModerationService.setWomenVerified(driverId, true, "In-person verification completed"))
                .thenReturn(detail);

        mockMvc.perform(patch("/api/v1/admin/drivers/{driverId}/women-verified", driverId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"womenVerified\":true,\"reason\":\"In-person verification completed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.womenVerified").value(true));

        // Blank reject reason fails DTO validation with VALIDATION_ERROR
        mockMvc.perform(post("/api/v1/admin/drivers/{driverId}/reject", driverId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }
}
