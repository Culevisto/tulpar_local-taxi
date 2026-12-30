package kg.tulpar;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.application.RefreshTokenTxHelper;
import kg.tulpar.identity.domain.TokenHasher;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenJpaRepository;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.sharing.application.ShareTokenCipher;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FrontendFeedbackImprovementsTest {

    @Test
    void refreshGraceWindowReturnsSameRotatedPairWithin15SecondsAndRevokesAfter() {
        RefreshTokenJpaRepository repo = mock(RefreshTokenJpaRepository.class);
        TokenHasher hasher = new TokenHasher();
        JwtTokenService jwt = mock(JwtTokenService.class);
        AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-30T12:00:00Z"));
        TimeProvider tp = new TimeProvider() {
            @Override
            public Instant now() {
                return clockRef.get();
            }

            @Override
            public Clock clock() {
                return Clock.fixed(clockRef.get(), ZoneOffset.UTC);
            }
        };
        TulparProperties props = new TulparProperties(
                "http://localhost:8000", "https://tulpar.kg/track",
                new TulparProperties.SecurityProperties(
                        "secret-key-min-32-chars-for-tests-1234", "", "", 900, 30, 15,
                        "pepper", List.of("http://localhost:5173"), List.of("http://localhost:5174")),
                null, null
        );
        RefreshTokenTxHelper helper = new RefreshTokenTxHelper(repo, hasher, jwt, tp, props);

        UUID userId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();
        UUID childId = UUID.randomUUID();
        String oldRaw = "rt_live_old";
        String oldHash = hasher.sha256Hex(oldRaw);
        RefreshTokenEntity parent = new RefreshTokenEntity(
                userId, RefreshTokenEntity.SubjectType.USER, familyId, oldHash,
                clockRef.get().plusSeconds(3600), clockRef.get().minusSeconds(60)
        );
        RefreshTokenEntity child = new RefreshTokenEntity(
                userId, RefreshTokenEntity.SubjectType.USER, familyId, "child-hash",
                clockRef.get().plusSeconds(3600), clockRef.get()
        );
        ReflectionTestUtils.setField(child, "id", childId);

        when(repo.findByTokenHashForUpdate(oldHash)).thenReturn(Optional.of(parent));
        when(repo.save(any(RefreshTokenEntity.class))).thenAnswer(inv -> {
            RefreshTokenEntity e = inv.getArgument(0);
            if (e.getId() == null && !e.isRevoked()) {
                ReflectionTestUtils.setField(e, "id", childId);
            }
            return e;
        });
        when(repo.findById(childId)).thenReturn(Optional.of(child));
        when(jwt.issueAccessToken(eq(userId), eq(UserRole.COMMUTER), eq(JwtTokenService.AUDIENCE_CLIENT)))
                .thenReturn(new JwtTokenService.IssuedAccessToken("at-2", clockRef.get().plusSeconds(900)));

        var first = helper.lockAndRotate(oldRaw, RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT, id -> UserRole.COMMUTER);
        assertThat(first.outcome()).isEqualTo(RefreshTokenTxHelper.RotateOutcome.ROTATED);

        // Replay within 5 seconds -> returns exact same rotated pair, does NOT revoke family.
        clockRef.set(clockRef.get().plusSeconds(5));
        var withinGrace = helper.lockAndRotate(oldRaw, RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT, id -> UserRole.COMMUTER);
        assertThat(withinGrace.outcome()).isEqualTo(RefreshTokenTxHelper.RotateOutcome.ROTATED);
        assertThat(withinGrace.subject().tokens().refreshToken()).isEqualTo(first.subject().tokens().refreshToken());
        verify(repo, never()).revokeFamily(any(), any());

        // Replay after 20 seconds (> 15s grace) -> revokes family.
        clockRef.set(clockRef.get().plusSeconds(15));
        var afterGrace = helper.lockAndRotate(oldRaw, RefreshTokenEntity.SubjectType.USER,
                JwtTokenService.AUDIENCE_CLIENT, id -> UserRole.COMMUTER);
        assertThat(afterGrace.outcome()).isEqualTo(RefreshTokenTxHelper.RotateOutcome.REUSED);
        verify(repo).revokeFamily(eq(familyId), eq(clockRef.get()));
    }

    @Test
    void shareTokenCipherRoundTripsWithRandomIvAndRejectsTampering() {
        TulparProperties props = new TulparProperties(
                "http://localhost:8000", "https://tulpar.kg/track",
                new TulparProperties.SecurityProperties(
                        "secret-key-min-32-chars-for-tests-1234", "", "", 900, 30, 15,
                        "test-otp-pepper", List.of(), List.of()),
                null, null
        );
        ShareTokenCipher cipher = new ShareTokenCipher(props);
        String token = "share_tok_abc123XYZ";
        String enc1 = cipher.encrypt(token);
        String enc2 = cipher.encrypt(token);

        assertThat(enc1).isNotEqualTo(enc2);
        assertThat(cipher.decrypt(enc1)).contains(token);
        assertThat(cipher.decrypt(enc2)).contains(token);
        assertThat(cipher.decrypt("not-valid-ciphertext")).isEmpty();
    }

    @Test
    void phoneNumberUsesCustomFieldNameInValidationError() {
        assertThatThrownBy(() -> PhoneNumber.normalize("12345", "contactPhone"))
                .isInstanceOf(TulparException.class)
                .satisfies(ex -> {
                    TulparException te = (TulparException) ex;
                    assertThat(te.getErrorCode()).isEqualTo(ErrorCode.INVALID_KG_PHONE);
                    assertThat(te.getFieldErrors()).hasSize(1);
                    assertThat(te.getFieldErrors().getFirst().field()).isEqualTo("contactPhone");
                });
    }
}
