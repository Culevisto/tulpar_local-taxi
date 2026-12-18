package kg.tulpar.pricing.api;

import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.geo.api.GeoController;
import kg.tulpar.geo.application.GeoQueryService;
import kg.tulpar.geo.application.TrafficTileService;
import kg.tulpar.geo.domain.TrafficTilePort;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.ProblemDetailResponseWriter;
import kg.tulpar.identity.infrastructure.security.SecurityConfig;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import kg.tulpar.pricing.application.PricingService;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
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

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PricingController.class, GeoController.class})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        TrafficTileAndPricingWebMvcTest.MockSecurityConfig.class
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
class TrafficTileAndPricingWebMvcTest {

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
    private PricingService pricingService;

    @MockitoBean
    private GeoQueryService geoQueryService;

    @MockitoBean
    private TrafficTileService trafficTileService;

    @Test
    void enforcesPricingAuthAndAllowsClientPlusCrmOnTrafficTileProxy() throws Exception {
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();

        String commuterJwt = jwtTokenService.issueAccessToken(commuterId, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        String driverJwt = jwtTokenService.issueAccessToken(driverId, UserRole.DRIVER, JwtTokenService.AUDIENCE_CLIENT).token();
        String managerJwt = jwtTokenService.issueAccessToken(managerId, UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();

        byte[] png = new byte[]{1, 2, 3};
        when(trafficTileService.getFlowTile(13, 5794, 3010))
                .thenReturn(new TrafficTilePort.TilePayload(png, TrafficSource.SYNTHETIC_FALLBACK));

        mockMvc.perform(get("/api/v1/traffic/tiles/13/5794/3010.png")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(header().string("X-Traffic-Source", "SYNTHETIC_FALLBACK"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("max-age=60")));

        // CRM staff can also read traffic tiles with tulpar-crm audience
        mockMvc.perform(get("/api/v1/traffic/tiles/13/5794/3010.png")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(status().isOk());

        // DRIVER cannot request /pricing/quote
        String body = """
                {
                  "orderType": "SINGLE",
                  "womenOnly": false,
                  "stops": [
                    {"sequence": 0, "type": "PICKUP", "lat": 42.81842, "lng": 74.62891, "address": "Asanbay"},
                    {"sequence": 1, "type": "DROPOFF", "lat": 42.87592, "lng": 74.60371, "address": "Chuy"}
                  ]
                }
                """;
        mockMvc.perform(post("/api/v1/pricing/quote")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // COMMUTER succeeds
        var quoteResp = new PricingService.QuoteResponse(
                "v1.2.0", 7840, 840, 1290, 0.65,
                CongestionLevel.MODERATE, TrafficSource.TOMTOM_LIVE, "poly",
                Instant.parse("2026-12-18T14:35:00Z"),
                List.of(new PricingService.ClassQuoteView(
                        UUID.randomUUID(), CarClass.COMFORT, 3, 300, "KGS", 27500,
                        new PricingEngineClientPort.EngineBreakdown(9500, 11500, 4000, 2500, 0))));
        when(pricingService.createQuote(eq(commuterId), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(quoteResp);

        mockMvc.perform(post("/api/v1/pricing/quote")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pricingVersion").value("v1.2.0"))
                .andExpect(jsonPath("$.quotes[0].totalAmountMinorUnits").value(27500));
    }
}
