package kg.tulpar.payment.api;

import kg.tulpar.admin.api.AdminComplaintController;
import kg.tulpar.admin.api.AdminOrganizationController;
import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.ProblemDetailResponseWriter;
import kg.tulpar.identity.infrastructure.security.SecurityConfig;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import kg.tulpar.admin.application.AdminComplaintService;
import kg.tulpar.admin.application.AdminOrganizationService;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.payment.application.CashPaymentService;
import kg.tulpar.payment.application.DriverLedgerQueryService;
import kg.tulpar.payment.application.QrPaymentService;
import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.rating.api.RatingController;
import kg.tulpar.rating.application.RatingAndComplaintService;
import kg.tulpar.rating.domain.RatingAdminPort;
import kg.tulpar.sharing.api.ShareTripController;
import kg.tulpar.sharing.application.ShareTripService;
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

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        PaymentController.class,
        DriverLedgerController.class,
        RatingController.class,
        ShareTripController.class,
        AdminOrganizationController.class,
        AdminComplaintController.class
})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        M7WebMvcTest.MockSecurityConfig.class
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
class M7WebMvcTest {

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
                    // Active for test slice.
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private QrPaymentService qrPaymentService;

    @MockitoBean
    private CashPaymentService cashPaymentService;

    @MockitoBean
    private DriverLedgerQueryService driverLedgerQueryService;

    @MockitoBean
    private RatingAndComplaintService ratingService;

    @MockitoBean
    private ShareTripService shareTripService;

    @MockitoBean
    private AdminOrganizationService adminOrganizationService;

    @MockitoBean
    private AdminComplaintService adminComplaintService;

    @Test
    void enforcesPublicShareTripAndPaymentLedgerAndAdminOrgContracts() throws Exception {
        // 1. Public Share Trip endpoint works WITHOUT Authorization header
        when(shareTripService.getPublicTrack("tok123")).thenReturn(
                new ShareTripService.PublicTrackResponse(
                        TripStatus.IN_PROGRESS, "Azamat",
                        new ShareTripService.PublicVehicleView("Toyota", "Camry", "White", "01KG 482 ABC"),
                        "Asanbay", "Chuy 148", 62.0, 420, "poly",
                        new ShareTripService.PublicLocationView(42.85, 74.61, 350.0, Instant.now()), null));

        mockMvc.perform(get("/api/v1/trips/track/tok123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.driverFirstName").value("Azamat"))
                .andExpect(jsonPath("$.driverLocation.lat").value(42.85));

        // 2. Driver ledger requires DRIVER
        UUID driverId = UUID.randomUUID();
        String driverJwt = jwtTokenService.issueAccessToken(driverId, UserRole.DRIVER, JwtTokenService.AUDIENCE_CLIENT).token();
        String commuterJwt = jwtTokenService.issueAccessToken(UUID.randomUUID(), UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();

        mockMvc.perform(get("/api/v1/drivers/me/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt))
                .andExpect(status().isForbidden());

        when(driverLedgerQueryService.getDriverLedger(driverId, null, null, null, null)).thenReturn(
                new PaymentModels.DriverLedgerResponse(
                        new PaymentModels.LedgerSummaryView(-825, -825, 27500, 825, 1, "KGS"),
                        List.of(new PaymentModels.LedgerItemView(
                                UUID.randomUUID(), UUID.randomUUID(),
                                LedgerEntryType.CASH_COMMISSION_DEBIT, -825, 3.0, 27500L, Instant.now())),
                        new PageInfo(null, false, 20)));

        mockMvc.perform(get("/api/v1/drivers/me/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.currentBalanceMinorUnits").value(-825))
                .andExpect(jsonPath("$.items[0].type").value("CASH_COMMISSION_DEBIT"));

        // 3. Admin org creation requires ADMIN/MANAGER
        String managerJwt = jwtTokenService.issueAccessToken(UUID.randomUUID(), UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        var orgDetail = new OrganizationAdminPort.OrganizationDetail(
                UUID.randomUUID(), "Bishkek Coffee LLC", "01234567890123", "fin@roasters.kg",
                "+996555111222", true, Instant.now());
        when(adminOrganizationService.createOrganization("Bishkek Coffee LLC", "01234567890123", "fin@roasters.kg", "+996555111222"))
                .thenReturn(orgDetail);

        mockMvc.perform(post("/api/v1/admin/organizations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Bishkek Coffee LLC",
                                  "taxId": "01234567890123",
                                  "billingEmail": "fin@roasters.kg",
                                  "contactPhone": "+996555111222"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Bishkek Coffee LLC"));

        // 4. Mock QR confirmation returns PAID
        UUID paymentId = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        when(qrPaymentService.confirmMockQr(paymentId, UUID.fromString(
                jwtTokenService.parseAndValidate(commuterJwt, JwtTokenService.AUDIENCE_CLIENT).subjectId().toString()),
                "SUCCESS", key))
                .thenReturn(new PaymentModels.MockConfirmResponse(paymentId, PaymentStatus.PAID, Instant.now()));

        mockMvc.perform(post("/api/v1/payments/{paymentId}/mock-confirm", paymentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"SUCCESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));
    }
}
