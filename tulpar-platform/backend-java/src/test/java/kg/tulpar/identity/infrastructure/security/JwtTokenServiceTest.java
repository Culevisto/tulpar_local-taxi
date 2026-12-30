package kg.tulpar.identity.infrastructure.security;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-18T10:00:00Z");

    private JwtTokenService createService(Instant currentNow) {
        var props = new TulparProperties(
                "http://localhost:8000",
                "https://tulpar.kg/track",
                new TulparProperties.SecurityProperties(
                        "test-jwt-secret-key-at-least-32-bytes-long",
                        "", "", 900, 30, 15, "test-pepper", List.of(), List.of()
                ),
                new TulparProperties.SmsProperties("logging"),
                new TulparProperties.GeoProperties("", "TestAgent")
        );
        return new JwtTokenService(props, new TimeProvider() {
            @Override
            public Instant now() {
                return currentNow;
            }

            @Override
            public Clock clock() {
                return Clock.fixed(currentNow, ZoneOffset.UTC);
            }
        });
    }

    @Test
    void enforcesStrictAudienceSeparationBetweenClientAndCrm() {
        JwtTokenService service = createService(FIXED_NOW);
        UUID userId = UUID.randomUUID();
        String clientToken = service.issueAccessToken(userId, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();

        AuthenticatedPrincipal valid = service.parseAndValidate(clientToken, JwtTokenService.AUDIENCE_CLIENT);
        assertThat(valid.subjectId()).isEqualTo(userId);
        assertThat(valid.role()).isEqualTo(UserRole.COMMUTER);

        assertThatThrownBy(() -> service.parseAndValidate(clientToken, JwtTokenService.AUDIENCE_CRM))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void rejectsExpiredJwtAsUnauthorized() {
        JwtTokenService issuer = createService(FIXED_NOW);
        String token = issuer.issueAccessToken(UUID.randomUUID(), UserRole.DRIVER, JwtTokenService.AUDIENCE_CLIENT).token();

        JwtTokenService validatorLater = createService(FIXED_NOW.plusSeconds(901));
        assertThatThrownBy(() -> validatorLater.parseAndValidate(token, JwtTokenService.AUDIENCE_CLIENT))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }
}
