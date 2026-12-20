package kg.tulpar.identity.domain;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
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

    public static final String DEV_FALLBACK_PEPPER = "dev-only-otp-hmac-pepper-change-in-prod-2026";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private final String pepper;
    private final Environment environment;
    private final String devStaticOtp;
    private final SecretKeySpec keySpec;
    private final SecureRandom secureRandom = new SecureRandom();

    public OtpHasher(String pepper) {
        this(pepper, null, null);
    }

    public OtpHasher(String pepper, Environment environment) {
        this(pepper, environment, null);
    }

    @Autowired
    public OtpHasher(
            @Value("${tulpar.security.otp-pepper:dev-only-otp-hmac-pepper-change-in-prod-2026}") String pepper,
            Environment environment,
            @Value("${tulpar.security.dev-static-otp:}") String devStaticOtp
    ) {
        this.pepper = pepper;
        this.environment = environment;
        this.devStaticOtp = devStaticOtp == null ? "" : devStaticOtp.trim();
        this.keySpec = new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), HMAC_SHA256);
    }

    @PostConstruct
    void rejectDefaultPepperInProduction() {
        if (!devStaticOtp.isEmpty() && !devStaticOtp.matches("^[0-9]{6}$")) {
            throw new IllegalStateException("tulpar.security.dev-static-otp must be a 6-digit numeric code.");
        }
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod"))) {
            if (pepper == null || pepper.isBlank() || DEV_FALLBACK_PEPPER.equals(pepper)) {
                throw new IllegalStateException(
                        "TULPAR_OTP_PEPPER must be explicitly configured with a non-default secret in prod."
                );
            }
            if (!devStaticOtp.isEmpty()) {
                throw new IllegalStateException(
                        "TULPAR_DEV_STATIC_OTP MUST NOT be configured in prod profile."
                );
            }
        }
    }

    public String generateSixDigitCode() {
        if (!devStaticOtp.isEmpty()
                && environment != null
                && environment.acceptsProfiles(Profiles.of("dev"))
                && !environment.acceptsProfiles(Profiles.of("prod"))) {
            return devStaticOtp;
        }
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
