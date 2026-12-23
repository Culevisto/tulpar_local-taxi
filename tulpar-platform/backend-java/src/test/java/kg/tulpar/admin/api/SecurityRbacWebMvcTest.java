package kg.tulpar.admin.api;

import kg.tulpar.admin.application.AuditLogQueryService;
import kg.tulpar.admin.application.StaffManagementService;
import kg.tulpar.admin.application.SystemSettingsService;
import kg.tulpar.admin.application.UserModerationService;
import kg.tulpar.admin.domain.SystemSettingsPort;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.api.GlobalExceptionHandler;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.api.UserController;
import kg.tulpar.identity.application.UserAccountService;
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

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AdminGovernanceController.class, UserController.class})
@Import({
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailResponseWriter.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class,
        SecurityRbacWebMvcTest.MockStatusConfig.class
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
class SecurityRbacWebMvcTest {

    private static final UUID BLOCKED_USER_ID = UUID.fromString("00000000-0000-4000-8000-000000000099");

    @TestConfiguration
    @EnableConfigurationProperties(TulparProperties.class)
    static class MockStatusConfig {
        @Bean
        SubjectStatusValidator testSubjectStatusValidator() {
            return new SubjectStatusValidator() {
                @Override
                public boolean supports(String audience) {
                    return true;
                }

                @Override
                public void validateActive(UUID subjectId, UserRole role) {
                    if (BLOCKED_USER_ID.equals(subjectId)) {
                        throw new TulparException(ErrorCode.ACCOUNT_BLOCKED, "Account blocked.");
                    }
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private UserModerationService userModerationService;

    @MockitoBean
    private AuditLogQueryService auditLogQueryService;

    @MockitoBean
    private SystemSettingsService systemSettingsService;

    @MockitoBean
    private StaffManagementService staffManagementService;

    @MockitoBean
    private UserAccountService userAccountService;

    @Test
    void rejectsUnauthenticatedRequestsWithRfc7807() throws Exception {
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void blocksCrossAudienceTokenUsage() throws Exception {
        String clientToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        String crmToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.ADMIN, JwtTokenService.AUDIENCE_CRM).token();
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    void enforcesAdminOnlyOnSettingsAndStaffWhileAllowingManagerOnAuditLogs() throws Exception {
        String managerToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        String adminToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.ADMIN, JwtTokenService.AUDIENCE_CRM).token();

        when(auditLogQueryService.listAuditLogs(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CursorPage<>(List.of(), new PageInfo(null, false, 20)));
        when(systemSettingsService.getSettings())
                .thenReturn(new SystemSettingsPort.SettingsView(3.0, 20, 300, List.of("700")));

        mockMvc.perform(get("/api/v1/admin/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/admin/staff")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/admin/settings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commissionRatePercent").value(3.0));
    }

    @Test
    void rejectsBlockedUsersImmediatelyAndAllowsActiveUsers() throws Exception {
        String blockedToken = jwtTokenService.issueAccessToken(
                BLOCKED_USER_ID, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + blockedToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_BLOCKED"));

        UUID activeId = UUID.randomUUID();
        when(userAccountService.getUserView(activeId)).thenReturn(new UserAccountService.UserView(
                activeId, "+996700123456", UserRole.COMMUTER, "Aibek", "T",
                Gender.MALE, false, AccountStatus.ACTIVE, 5.0, 0, null
        ));
        String activeToken = jwtTokenService.issueAccessToken(
                activeId, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + activeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("+996700123456"));
    }

    @Test
    void restrictsActuatorPrometheusToCrmAdminWhileAllowingAdminThroughFilterChain() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        String commuterToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        String managerToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        String adminToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.ADMIN, JwtTokenService.AUDIENCE_CRM).token();
        // Actuator endpoint beans are not registered in @WebMvcTest; reaching 404 proves authorization succeeded.
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }
}
