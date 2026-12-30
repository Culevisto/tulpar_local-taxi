package kg.tulpar.trip.api;

import kg.tulpar.admin.api.AdminTripController;
import kg.tulpar.admin.application.AdminTripCommandService;
import kg.tulpar.admin.application.AdminTripQueryService;
import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.ProblemDetailResponseWriter;
import kg.tulpar.identity.infrastructure.security.SecurityConfig;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import kg.tulpar.trip.application.DispatchOfferResponseService;
import kg.tulpar.trip.application.TripCancellationService;
import kg.tulpar.trip.application.TripCreationService;
import kg.tulpar.trip.application.TripProgressionService;
import kg.tulpar.trip.application.TripReadService;
import kg.tulpar.trip.domain.TripAdminPort;
import kg.tulpar.trip.domain.TripModels;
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
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {TripController.class, AdminTripController.class})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        TripAndAdminTripWebMvcTest.MockSecurityConfig.class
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
class TripAndAdminTripWebMvcTest {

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
                    // Always active.
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private TripCreationService creationService;

    @MockitoBean
    private TripReadService readService;

    @MockitoBean
    private TripCancellationService cancellationService;

    @MockitoBean
    private TripProgressionService progressionService;

    @MockitoBean
    private DispatchOfferResponseService offerResponseService;

    @MockitoBean
    private AdminTripCommandService adminTripCommandService;

    @MockitoBean
    private AdminTripQueryService adminTripQueryService;

    @Test
    void enforcesTripAndAdminForceCancelContracts() throws Exception {
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        String commuterJwt = jwtTokenService.issueAccessToken(commuterId, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        String driverJwt = jwtTokenService.issueAccessToken(driverId, UserRole.DRIVER, JwtTokenService.AUDIENCE_CLIENT).token();
        String managerJwt = jwtTokenService.issueAccessToken(managerId, UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();

        TripModels.TripView sampleTrip = new TripModels.TripView(
                tripId, TripStatus.SEARCHING_DRIVER, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.MOCK_QR, PaymentStatus.PENDING, "KGS", 27500, 7840, 0, 0.0, true,
                TrafficSource.TOMTOM_LIVE, "poly", List.of(),
                new TripModels.CommuterSummaryView(commuterId, "Aibek", 4.9, null),
                null, null, null, false,
                new TripModels.TripTimestampsView(Instant.now(), null, null, null, null, null),
                "Gate 2", null, null, null, null);

        String idempKey = UUID.randomUUID().toString();
        when(creationService.createTrip(eq(commuterId), eq(quoteId), eq(PaymentMethod.MOCK_QR), eq("Gate 2"), eq(idempKey)))
                .thenReturn(sampleTrip);

        // COMMUTER creates trip -> 201 Created
        mockMvc.perform(post("/api/v1/trips")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt)
                        .header("Idempotency-Key", idempKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quoteId\":\"" + quoteId + "\",\"paymentMethod\":\"MOCK_QR\",\"comment\":\"Gate 2\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SEARCHING_DRIVER"))
                .andExpect(jsonPath("$.lockedFareMinorUnits").value(27500));

        // DRIVER cannot create trip
        mockMvc.perform(post("/api/v1/trips")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt)
                        .header("Idempotency-Key", idempKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quoteId\":\"" + quoteId + "\",\"paymentMethod\":\"MOCK_QR\"}"))
                .andExpect(status().isForbidden());

        // GET /trips/active returns 204 when empty
        when(readService.getActiveTrip(driverId)).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/v1/trips/active")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt))
                .andExpect(status().isNoContent());

        // CRM force-cancel validates min 10-char reason
        mockMvc.perform(post("/api/v1/admin/trips/{tripId}/force-cancel", tripId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        when(adminTripCommandService.forceCancelTrip(tripId, managerId, "MANAGER", "Vehicle breakdown at 80% route"))
                .thenReturn(sampleTrip);
        mockMvc.perform(post("/api/v1/admin/trips/{tripId}/force-cancel", tripId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Vehicle breakdown at 80% route\"}"))
                .andExpect(status().isOk());

        // GET /admin/trips/{tripId} includes trip, events, payment, ratings, complaints
        when(adminTripQueryService.getTripDetail(tripId)).thenReturn(
                new AdminTripQueryService.TripAdminDetail(
                        sampleTrip,
                        List.of(),
                        new kg.tulpar.trip.domain.TripPaymentSnapshotPort.PaymentAdminSnapshot(
                                UUID.randomUUID(), PaymentMethod.MOCK_QR, PaymentStatus.PAID,
                                27500L, "KGS", "mock-1", Instant.now()),
                        List.of(),
                        List.of()
                ));
        mockMvc.perform(get("/api/v1/admin/trips/{tripId}", tripId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trip.id").value(tripId.toString()))
                .andExpect(jsonPath("$.payment.status").value("PAID"))
                .andExpect(jsonPath("$.ratings").isArray())
                .andExpect(jsonPath("$.complaints").isArray());
    }
}
