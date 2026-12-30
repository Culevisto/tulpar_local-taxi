package kg.tulpar.analytics;

import kg.tulpar.admin.api.AdminAnalyticsController;
import kg.tulpar.admin.api.AdminGovernanceController;
import kg.tulpar.admin.application.AuditLogQueryService;
import kg.tulpar.admin.application.StaffManagementService;
import kg.tulpar.admin.application.SystemSettingsService;
import kg.tulpar.admin.application.UserModerationService;
import kg.tulpar.admin.domain.SystemSettingsPort;
import kg.tulpar.analytics.application.AnalyticsExportWriter;
import kg.tulpar.analytics.domain.AnalyticsQueryPort;
import kg.tulpar.analytics.infrastructure.persistence.AnalyticsJdbcRepository;
import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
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
import org.springframework.scheduling.concurrent.ConcurrentTaskExecutor;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AdminAnalyticsController.class, AdminGovernanceController.class})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        AnalyticsExportAndRbacTest.MockSecurityConfig.class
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
class AnalyticsExportAndRbacTest {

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
                    // Active.
                }
            };
        }

        @Bean
        WebMvcConfigurer syncAsyncConfigurer() {
            return new WebMvcConfigurer() {
                @Override
                public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
                    configurer.setTaskExecutor(new ConcurrentTaskExecutor(Runnable::run));
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private AnalyticsQueryPort analyticsPort;

    @MockitoBean
    private UserModerationService userModerationService;

    @MockitoBean
    private AuditLogQueryService auditLogQueryService;

    @MockitoBean
    private SystemSettingsService systemSettingsService;

    @MockitoBean
    private StaffManagementService staffManagementService;

    @Test
    void writesValidCsvAndBinaryParquetFilesWithZeroPii() {
        AnalyticsExportWriter writer = new AnalyticsExportWriter();
        Instant created = Instant.parse("2026-12-18T10:00:00Z");
        Instant completed = Instant.parse("2026-12-18T10:18:00Z");
        List<AnalyticsJdbcRepository.TripAnalyticsExportRow> rows = List.of(
                new AnalyticsJdbcRepository.TripAnalyticsExportRow(
                        UUID.randomUUID(), "SINGLE", "COMFORT", 2,
                        42.81842, 74.62891, 42.87592, 74.60371,
                        7840, 7910, 1200, 1080, 0.65, "MODERATE", "TOMTOM_LIVE",
                        16, 5, created, completed)
        );

        ByteArrayOutputStream csvOut = new ByteArrayOutputStream();
        writer.writeTripsCsv(rows, csvOut);
        String csvText = csvOut.toString(StandardCharsets.UTF_8);
        assertThat(csvText).contains("trip_id,order_type,car_class");
        assertThat(csvText).contains("TOMTOM_LIVE");
        assertThat(csvText).doesNotContain("+996");

        ByteArrayOutputStream parquetOut = new ByteArrayOutputStream();
        writer.writeTripsParquet(rows, parquetOut);
        byte[] parquetBytes = parquetOut.toByteArray();
        // Apache Parquet files strictly start and end with ASCII "PAR1"
        assertThat(parquetBytes.length).isGreaterThan(100);
        assertThat(new String(parquetBytes, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");
        assertThat(new String(parquetBytes, parquetBytes.length - 4, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");
    }

    @Test
    void enforcesAdminVsManagerRbacAndStreamsParquetDownload() throws Exception {
        String managerJwt = jwtTokenService.issueAccessToken(UUID.randomUUID(), UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        String adminJwt = jwtTokenService.issueAccessToken(UUID.randomUUID(), UserRole.ADMIN, JwtTokenService.AUDIENCE_CRM).token();

        // MANAGER gets 403 on /admin/settings and /admin/staff
        mockMvc.perform(get("/api/v1/admin/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/staff")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(status().isForbidden());

        // ADMIN succeeds on /admin/settings
        when(systemSettingsService.getSettings()).thenReturn(
                new SystemSettingsPort.SettingsView(3.0, 20, 300, List.of("700")));
        mockMvc.perform(get("/api/v1/admin/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commissionRatePercent").value(3.0));

        // MANAGER can read /admin/analytics/summary and export PARQUET
        when(analyticsPort.getSummary(any(), any())).thenReturn(
                new AnalyticsQueryPort.SummaryView(100, 90, 8, 2, 90.0, 2_500_000L, 75_000L, 42.5, 12, 3, "KGS"));
        mockMvc.perform(get("/api/v1/admin/analytics/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completionRatePercent").value(90.0));

        doAnswer(inv -> {
            var out = inv.getArgument(4, java.io.OutputStream.class);
            out.write("PAR1TESTPAR1".getBytes(StandardCharsets.US_ASCII));
            return null;
        }).when(analyticsPort).exportDataset(
                eq(AnalyticsQueryPort.Dataset.TRIPS), eq(AnalyticsQueryPort.ExportFormat.PARQUET), any(), any(), any());

        MvcResult asyncRes = mockMvc.perform(get("/api/v1/admin/analytics/export")
                        .param("dataset", "TRIPS")
                        .param("format", "PARQUET")
                        .param("to", "2026-12-18T12:00:00Z")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(asyncRes))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        containsString("tulpar_trips_2026-12.parquet")));
    }
}
