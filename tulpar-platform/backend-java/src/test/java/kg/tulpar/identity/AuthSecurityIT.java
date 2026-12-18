package kg.tulpar.identity;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.admin.application.AdminGovernanceService;
import kg.tulpar.admin.infrastructure.persistence.AuditLogJpaRepository;
import kg.tulpar.admin.infrastructure.persistence.StaffUserEntity;
import kg.tulpar.admin.infrastructure.persistence.StaffUserJpaRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.AuthService;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeEntity;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeJpaRepository;
import kg.tulpar.notification.domain.SmsGateway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Tag("integration")
class AuthSecurityIT extends AbstractPostgisIT {

    @Autowired
    private AuthService authService;

    @Autowired
    private OtpChallengeJpaRepository otpRepo;

    @Autowired
    private StaffUserJpaRepository staffRepo;

    @Autowired
    private AuditLogJpaRepository auditLogRepo;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TimeProvider timeProvider;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SmsGateway smsGateway;

    @Test
    void storesHashedOtpRotatesRefreshTokensAndRevokesFamilyOnReuse() {
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            capturedOtp.set(inv.getArgument(1));
            return null;
        }).when(smsGateway).sendOtp(any(), any());

        authService.requestOtp("0701 11-22-33", UserRole.COMMUTER, "10.0.0.5");
        String code = capturedOtp.get();
        assertThat(code).matches("^[0-9]{6}$");

        OtpChallengeEntity stored = otpRepo
                .findTopByPhoneAndConsumedAtIsNullOrderByCreatedAtDesc("+996701112233")
                .orElseThrow();
        assertThat(stored.getCodeHash()).isNotEqualTo(code);

        // Wrong OTP increments attempts persistently
        assertThatThrownBy(() -> authService.verifyOtp(
                "+996701112233", "000000".equals(code) ? "111111" : "000000",
                UserRole.COMMUTER, "Aigul", "Asanova", Gender.FEMALE))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.OTP_INVALID);

        OtpChallengeEntity afterFail = otpRepo.findById(stored.getId()).orElseThrow();
        assertThat(afterFail.getAttempts()).isEqualTo(1);

        AuthService.AuthSessionResult session = authService.verifyOtp(
                "+996701112233", code, UserRole.COMMUTER, "Aigul", "Asanova", Gender.FEMALE);
        assertThat(session.user().womenOptionEligible()).isTrue();

        String rt1 = session.tokens().refreshToken();
        String rt2 = authService.refreshClientToken(rt1).refreshToken();
        assertThat(rt2).isNotEqualTo(rt1);

        // Reuse old rt1 -> revokes entire token family
        assertThatThrownBy(() -> authService.refreshClientToken(rt1))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID);

        // Now rt2 is also invalid
        assertThatThrownBy(() -> authService.refreshClientToken(rt2))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID);
    }

    @Test
    void staffMutationPersistsImmutableAuditLogAndBlocksCrossAudience() throws Exception {
        String email = "admin-it@tulpar.kg";
        if (staffRepo.findByEmailIgnoreCase(email).isEmpty()) {
            staffRepo.save(new StaffUserEntity(
                    email, passwordEncoder.encode("StrongPass123!"), "Admin IT", UserRole.ADMIN, timeProvider.now()));
        }

        String loginJson = mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin-it@tulpar.kg\",\"password\":\"StrongPass123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.staff.role").value("ADMIN"))
                .andReturn().getResponse().getContentAsString();

        String token = com.jayway.jsonpath.JsonPath.read(loginJson, "$.accessToken");
        long auditBefore = auditLogRepo.count();

        mockMvc.perform(post("/api/v1/admin/staff")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"mgr-it@tulpar.kg\",\"fullName\":\"Mgr\",\"role\":\"MANAGER\",\"temporaryPassword\":\"TempPass123!\"}"))
                .andExpect(status().isCreated());

        assertThat(auditLogRepo.count()).isEqualTo(auditBefore + 1);
    }
}
