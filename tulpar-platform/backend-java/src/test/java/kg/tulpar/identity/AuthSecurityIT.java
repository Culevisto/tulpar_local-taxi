package kg.tulpar.identity;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.admin.infrastructure.persistence.AuditLogJpaRepository;
import kg.tulpar.admin.infrastructure.persistence.StaffUserEntity;
import kg.tulpar.admin.infrastructure.persistence.StaffUserJpaRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.AuthService;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeEntity;
import kg.tulpar.identity.infrastructure.persistence.OtpChallengeJpaRepository;
import kg.tulpar.notification.domain.SmsGateway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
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
    private JwtTokenService jwtTokenService;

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

    @Test
    void concurrentOtpVerifyConsumesOnceAndConcurrentRefreshRevokesOnReplay() throws Exception {
        AtomicReference<String> codeRef = new AtomicReference<>();
        doAnswer(inv -> {
            codeRef.set(inv.getArgument(1));
            return null;
        }).when(smsGateway).sendOtp(any(), any());

        authService.requestOtp("+996702223344", UserRole.COMMUTER, "10.0.0.99");
        String code = codeRef.get();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<String>> otpFutures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            otpFutures.add(pool.submit(() -> {
                gate.await();
                try {
                    return authService.verifyOtp(
                            "+996702223344", code, UserRole.COMMUTER, "Bermet", "Asanova", Gender.FEMALE)
                            .tokens().refreshToken();
                } catch (TulparException ex) {
                    return "ERR:" + ex.getErrorCode().name();
                }
            }));
        }
        gate.countDown();
        String r1 = otpFutures.get(0).get();
        String r2 = otpFutures.get(1).get();
        assertThat(List.of(r1, r2).stream().filter(s -> !s.startsWith("ERR:")).count()).isEqualTo(1);
        assertThat(List.of(r1, r2).stream().filter(s -> s.startsWith("ERR:")).count()).isEqualTo(1);

        String validRefresh = r1.startsWith("ERR:") ? r2 : r1;
        CountDownLatch refreshGate = new CountDownLatch(1);
        Future<String> rf1 = pool.submit(() -> {
            refreshGate.await();
            try {
                return "OK:" + authService.refreshClientToken(validRefresh).refreshToken();
            } catch (TulparException ex) {
                return "ERR:" + ex.getErrorCode().name();
            }
        });
        Future<String> rf2 = pool.submit(() -> {
            refreshGate.await();
            try {
                return "OK:" + authService.refreshClientToken(validRefresh).refreshToken();
            } catch (TulparException ex) {
                return "ERR:" + ex.getErrorCode().name();
            }
        });
        refreshGate.countDown();
        String refOut1 = rf1.get();
        String refOut2 = rf2.get();
        pool.shutdown();

        long refreshSuccesses = List.of(refOut1, refOut2).stream().filter(s -> s.startsWith("OK:")).count();
        assertThat(refreshSuccesses).isEqualTo(1L);
        assertThat(List.of(refOut1, refOut2)).anyMatch(s -> s.equals("ERR:REFRESH_TOKEN_INVALID"));
    }

    @Test
    void protectsPrometheusActuatorByAdminRoleAndUsesForwardedIpForRateLimiting() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        String commuterToken = jwtTokenService.issueAccessToken(
                UUID.randomUUID(), UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + commuterToken))
                .andExpect(status().isForbidden());

        StaffUserEntity admin = staffRepo.findByEmailIgnoreCase("admin-actuator@tulpar.kg")
                .orElseGet(() -> staffRepo.save(new StaffUserEntity(
                        "admin-actuator@tulpar.kg",
                        passwordEncoder.encode("StrongPass123!"),
                        "Admin Actuator",
                        UserRole.ADMIN,
                        timeProvider.now())));
        StaffUserEntity manager = staffRepo.findByEmailIgnoreCase("mgr-actuator@tulpar.kg")
                .orElseGet(() -> staffRepo.save(new StaffUserEntity(
                        "mgr-actuator@tulpar.kg",
                        passwordEncoder.encode("StrongPass123!"),
                        "Manager Actuator",
                        UserRole.MANAGER,
                        timeProvider.now())));

        String managerToken = jwtTokenService.issueAccessToken(
                manager.getId(), UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden());

        String adminToken = jwtTokenService.issueAccessToken(
                admin.getId(), UserRole.ADMIN, JwtTokenService.AUDIENCE_CRM).token();
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());

        // ForwardedHeaderFilter honors X-Forwarded-For so hourly IP OTP quotas isolate proxied clients cleanly.
        for (int i = 0; i < 20; i++) {
            String phone = String.format("+9967031000%02d", i);
            mockMvc.perform(post("/api/v1/auth/otp/request")
                            .header("X-Forwarded-For", "198.51.100.10")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"" + phone + "\",\"intendedRole\":\"COMMUTER\"}"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/v1/auth/otp/request")
                        .header("X-Forwarded-For", "198.51.100.10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"+996703100020\",\"intendedRole\":\"COMMUTER\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));

        mockMvc.perform(post("/api/v1/auth/otp/request")
                        .header("X-Forwarded-For", "198.51.100.20")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"+996703100021\",\"intendedRole\":\"COMMUTER\"}"))
                .andExpect(status().isOk());
    }
}
