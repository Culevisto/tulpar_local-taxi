package kg.tulpar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.tulpar.admin.api.AdminAnalyticsController;
import kg.tulpar.admin.api.AdminComplaintController;
import kg.tulpar.admin.api.AdminDriverController;
import kg.tulpar.admin.api.AdminEntryPointController;
import kg.tulpar.admin.api.AdminGovernanceController;
import kg.tulpar.admin.api.AdminOrganizationController;
import kg.tulpar.admin.api.AdminTripController;
import kg.tulpar.admin.api.StaffAuthController;
import kg.tulpar.admin.application.AdminGovernanceService;
import kg.tulpar.admin.application.AdminTripQueryService;
import kg.tulpar.admin.application.StaffAuthService;
import kg.tulpar.analytics.domain.AnalyticsQueryPort;
import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.OpenApiConfig;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.driver.api.DriverController;
import kg.tulpar.driver.application.DriverService;
import kg.tulpar.geo.api.GeoController;
import kg.tulpar.geo.application.GeoQueryService;
import kg.tulpar.geo.application.TrafficTileService;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.api.AuthController;
import kg.tulpar.identity.api.DeviceController;
import kg.tulpar.identity.api.UserController;
import kg.tulpar.identity.application.AuthService;
import kg.tulpar.identity.application.UserAccountService;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.ProblemDetailResponseWriter;
import kg.tulpar.identity.infrastructure.security.SecurityConfig;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.payment.api.DriverLedgerController;
import kg.tulpar.payment.api.PaymentController;
import kg.tulpar.payment.application.PaymentService;
import kg.tulpar.pricing.api.PricingController;
import kg.tulpar.pricing.application.PricingService;
import kg.tulpar.rating.api.RatingController;
import kg.tulpar.rating.application.RatingAndComplaintService;
import kg.tulpar.sharing.api.ShareTripController;
import kg.tulpar.sharing.application.ShareTripService;
import kg.tulpar.trip.api.TripController;
import kg.tulpar.trip.application.TripDispatchService;
import kg.tulpar.trip.application.TripLifecycleService;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocPageableConfiguration;
import org.springdoc.core.configuration.SpringDocSecurityConfiguration;
import org.springdoc.core.configuration.SpringDocSortConfiguration;
import org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        AuthController.class,
        UserController.class,
        DeviceController.class,
        DriverController.class,
        GeoController.class,
        PricingController.class,
        TripController.class,
        PaymentController.class,
        DriverLedgerController.class,
        RatingController.class,
        ShareTripController.class,
        StaffAuthController.class,
        AdminGovernanceController.class,
        AdminDriverController.class,
        AdminTripController.class,
        AdminOrganizationController.class,
        AdminEntryPointController.class,
        AdminComplaintController.class,
        AdminAnalyticsController.class
})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        OpenApiConfig.class,
        OpenApiContractGenerationTest.TestSecurityConfig.class
})
@ImportAutoConfiguration({
        SpringDocConfiguration.class,
        SpringDocConfigProperties.class,
        SpringDocSpecPropertiesConfiguration.class,
        SpringDocSecurityConfiguration.class,
        SpringDocPageableConfiguration.class,
        SpringDocSortConfiguration.class,
        SpringDocWebMvcConfiguration.class,
        MultipleOpenApiSupportConfiguration.class
})
@TestPropertySource(properties = {
        "springdoc.api-docs.enabled=true",
        "tulpar.ml-service-url=http://localhost:8000",
        "tulpar.public-track-base-url=https://tulpar.kg/track",
        "tulpar.security.jwt-secret=test-openapi-secret-key-at-least-32-chars",
        "tulpar.security.access-token-ttl-seconds=900",
        "tulpar.security.refresh-token-ttl-days=30",
        "tulpar.security.otp-pepper=test-pepper",
        "tulpar.security.client-cors-origins=http://localhost:5173",
        "tulpar.security.crm-cors-origins=http://localhost:5174"
})
class OpenApiContractGenerationTest {

    @TestConfiguration
    @EnableConfigurationProperties(TulparProperties.class)
    static class TestSecurityConfig {
        @Bean
        SubjectStatusValidator testSubjectStatusValidator() {
            return new SubjectStatusValidator() {
                @Override
                public boolean supports(String audience) {
                    return true;
                }

                @Override
                public void validateActive(UUID subjectId, UserRole role) {
                    // Active.
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean private AuthService authService;
    @MockitoBean private UserAccountService userAccountService;
    @MockitoBean private StaffAuthService staffAuthService;
    @MockitoBean private AdminGovernanceService governanceService;
    @MockitoBean private DriverService driverService;
    @MockitoBean private EntryPointQueryPort entryPointPort;
    @MockitoBean private GeoQueryService geoQueryService;
    @MockitoBean private TrafficTileService trafficTileService;
    @MockitoBean private PricingService pricingService;
    @MockitoBean private TripLifecycleService lifecycleService;
    @MockitoBean private AdminTripQueryService adminTripQueryService;
    @MockitoBean private TripDispatchService dispatchService;
    @MockitoBean private PaymentService paymentService;
    @MockitoBean private OrganizationAdminPort orgAdminPort;
    @MockitoBean private RatingAndComplaintService ratingService;
    @MockitoBean private ShareTripService shareTripService;
    @MockitoBean private AnalyticsQueryPort analyticsPort;

    @Test
    void generatesOpenApiSpecMatchingAllContractEndpointsAndSavesJson() throws Exception {
        String rawJson = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = objectMapper.readTree(rawJson);
        JsonNode paths = root.path("paths");
        assertThat(paths.has("/api/v1/auth/otp/request")).isTrue();
        assertThat(paths.has("/api/v1/auth/otp/verify")).isTrue();
        assertThat(paths.has("/api/v1/auth/refresh")).isTrue();
        assertThat(paths.has("/api/v1/auth/logout")).isTrue();
        assertThat(paths.has("/api/v1/users/me")).isTrue();
        assertThat(paths.has("/api/v1/devices/push-token")).isTrue();
        assertThat(paths.has("/api/v1/geo/search")).isTrue();
        assertThat(paths.has("/api/v1/geo/reverse")).isTrue();
        assertThat(paths.has("/api/v1/entry-points/nearby")).isTrue();
        assertThat(paths.has("/api/v1/traffic/tiles/{z}/{x}/{y}.png")).isTrue();
        assertThat(paths.has("/api/v1/pricing/quote")).isTrue();
        assertThat(paths.has("/api/v1/trips")).isTrue();
        assertThat(paths.has("/api/v1/trips/active")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/cancel")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/offers/{offerId}/accept")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/offers/{offerId}/decline")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/status")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/stops/{stopId}/complete")).isTrue();
        assertThat(paths.has("/api/v1/drivers/me")).isTrue();
        assertThat(paths.has("/api/v1/drivers/me/profile")).isTrue();
        assertThat(paths.has("/api/v1/drivers/me/availability")).isTrue();
        assertThat(paths.has("/api/v1/drivers/me/ledger")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/payment/qr-intent")).isTrue();
        assertThat(paths.has("/api/v1/payments/{paymentId}/mock-confirm")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/payment/confirm-cash")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/ratings")).isTrue();
        assertThat(paths.has("/api/v1/complaints")).isTrue();
        assertThat(paths.has("/api/v1/trips/{tripId}/share")).isTrue();
        assertThat(paths.has("/api/v1/trips/track/{token}")).isTrue();
        assertThat(paths.has("/api/v1/admin/auth/login")).isTrue();
        assertThat(paths.has("/api/v1/admin/drivers")).isTrue();
        assertThat(paths.has("/api/v1/admin/trips/{tripId}/force-cancel")).isTrue();
        assertThat(paths.has("/api/v1/admin/organizations")).isTrue();
        assertThat(paths.has("/api/v1/admin/entry-points")).isTrue();
        assertThat(paths.has("/api/v1/admin/complaints/{id}")).isTrue();
        assertThat(paths.has("/api/v1/admin/users/{userId}/block")).isTrue();
        assertThat(paths.has("/api/v1/admin/audit-logs")).isTrue();
        assertThat(paths.has("/api/v1/admin/analytics/export")).isTrue();
        assertThat(paths.has("/api/v1/admin/settings")).isTrue();
        assertThat(paths.has("/api/v1/admin/staff")).isTrue();

        Path outPath = Path.of("../../docs/api/openapi-generated.json");
        if (Files.exists(outPath.getParent())) {
            String pretty = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
            Files.writeString(outPath, pretty + "\n", StandardCharsets.UTF_8);
        }
    }
}
