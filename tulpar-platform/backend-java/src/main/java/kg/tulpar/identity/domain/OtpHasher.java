package kg.tulpar.identity.domain;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

@Component
public class OtpHasher {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private final SecretKeySpec keySpec;
    private final SecureRandom secureRandom = new SecureRandom();

    public OtpHasher(
            @Value("${tulpar.security.otp-pepper:dev-only-otp-hmac-pepper-change-in-prod-2026}") String pepper
    ) {
        this.keySpec = new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), HMAC_SHA256);
    }

    public String generateSixDigitCode() {
        int code = secureRandom.nextInt(1_000_000);
        return String.format("%06d", code);
    }

    public String hash(String phoneE164, String otpCode) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(keySpec);
            byte[] digest = mac.doFinal((phoneE164 + ":" + otpCode).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute OTP HMAC", ex);
        }
    }

    public boolean matches(String phoneE164, String rawOtpCode, String expectedHashHex) {
        byte[] actual = hash(phoneE164, rawOtpCode).getBytes(StandardCharsets.UTF_8);
        byte[] expected = expectedHashHex.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(actual, expected);
    }
}
