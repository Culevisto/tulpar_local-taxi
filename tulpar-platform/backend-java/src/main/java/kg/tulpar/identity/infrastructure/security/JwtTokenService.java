package kg.tulpar.identity.infrastructure.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.annotation.PostConstruct;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class JwtTokenService {

    public static final String DEV_FALLBACK_JWT_SECRET =
            "dev-only-tulpar-hmac-sha256-secret-key-min-32-chars-2026";
    public static final String AUDIENCE_CLIENT = "tulpar-client";
    public static final String AUDIENCE_CRM = "tulpar-crm";
    private static final String CLAIM_ROLE = "role";

    private final TimeProvider timeProvider;
    private final TulparProperties properties;
    private final Environment environment;
    private final long accessTokenTtlSeconds;
    private final JWSAlgorithm algorithm;
    private final JWSSigner signer;
    private final JWSVerifier verifier;

    public JwtTokenService(TulparProperties properties, TimeProvider timeProvider) {
        this(properties, timeProvider, null);
    }

    @Autowired
    public JwtTokenService(TulparProperties properties, TimeProvider timeProvider, Environment environment) {
        this.timeProvider = timeProvider;
        this.properties = properties;
        this.environment = environment;
        this.accessTokenTtlSeconds = properties.security().accessTokenTtlSeconds() > 0
                ? properties.security().accessTokenTtlSeconds()
                : 900L;

        String privatePem = properties.security().jwtPrivateKeyPem();
        String publicPem = properties.security().jwtPublicKeyPem();
        if (privatePem != null && !privatePem.isBlank() && publicPem != null && !publicPem.isBlank()) {
            try {
                RSAPrivateKey privateKey = parseRsaPrivateKey(privatePem);
                RSAPublicKey publicKey = parseRsaPublicKey(publicPem);
                this.algorithm = JWSAlgorithm.RS256;
                this.signer = new RSASSASigner(privateKey);
                this.verifier = new RSASSAVerifier(publicKey);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to initialize RSA JWT keys", ex);
            }
        } else {
            byte[] secretBytes = deriveHmacKey(properties.security().jwtSecret());
            try {
                this.algorithm = JWSAlgorithm.HS256;
                this.signer = new MACSigner(secretBytes);
                this.verifier = new MACVerifier(secretBytes);
            } catch (JOSEException ex) {
                throw new IllegalStateException("Failed to initialize HMAC JWT signer", ex);
            }
        }
    }

    @PostConstruct
    void rejectDevSecretsInProduction() {
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod")) && algorithm == JWSAlgorithm.HS256) {
            String secret = properties.security().jwtSecret();
            if (secret == null || secret.isBlank() || secret.length() < 32 || DEV_FALLBACK_JWT_SECRET.equals(secret)) {
                throw new IllegalStateException(
                        "TULPAR_JWT_SECRET (>=32 chars) or RSA PEM keys must be configured in prod."
                );
            }
        }
    }

    public record IssuedAccessToken(String token, Instant expiresAt) {
    }

    public IssuedAccessToken issueAccessToken(UUID subjectId, UserRole role, String audience) {
        Instant now = timeProvider.now();
        Instant expiresAt = now.plusSeconds(accessTokenTtlSeconds);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subjectId.toString())
                .audience(audience)
                .claim(CLAIM_ROLE, role.name())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .build();

        SignedJWT jwt = new SignedJWT(new JWSHeader(algorithm), claims);
        try {
            jwt.sign(signer);
            return new IssuedAccessToken(jwt.serialize(), expiresAt);
        } catch (JOSEException ex) {
            throw new IllegalStateException("Failed to sign JWT", ex);
        }
    }

    public AuthenticatedPrincipal parseAndValidate(String token, String expectedAudience) {
        return parseAndValidate(token, Set.of(expectedAudience));
    }

    public AuthenticatedPrincipal parseAndValidate(String token, Set<String> acceptedAudiences) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!jwt.verify(verifier)) {
                throw unauthorized("Invalid JWT signature.");
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date exp = claims.getExpirationTime();
            if (exp == null || !exp.toInstant().isAfter(timeProvider.now())) {
                throw unauthorized("JWT access token expired.");
            }
            List<String> audiences = claims.getAudience();
            String matchedAudience = audiences == null ? null : audiences.stream()
                    .filter(acceptedAudiences::contains)
                    .findFirst()
                    .orElse(null);
            if (matchedAudience == null) {
                throw new TulparException(ErrorCode.FORBIDDEN, "JWT audience not valid for this endpoint.");
            }
            String rawSubject = claims.getSubject();
            String rawRole = claims.getStringClaim(CLAIM_ROLE);
            if (rawSubject == null || rawRole == null) {
                throw unauthorized("Malformed or invalid JWT token.");
            }
            UUID subjectId = UUID.fromString(rawSubject);
            UserRole role = UserRole.valueOf(rawRole);
            return new AuthenticatedPrincipal(subjectId, role, matchedAudience);
        } catch (TulparException ex) {
            throw ex;
        } catch (ParseException | JOSEException | IllegalArgumentException ex) {
            throw unauthorized("Malformed or invalid JWT token.");
        }
    }

    private TulparException unauthorized(String detail) {
        return new TulparException(ErrorCode.UNAUTHORIZED, detail);
    }

    private static byte[] deriveHmacKey(String rawSecret) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(rawSecret.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to derive HMAC key", ex);
        }
    }

    private static RSAPrivateKey parseRsaPrivateKey(String pem) throws Exception {
        String clean = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] decoded = Base64.getDecoder().decode(clean);
        return (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decoded));
    }

    private static RSAPublicKey parseRsaPublicKey(String pem) throws Exception {
        String clean = pem.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] decoded = Base64.getDecoder().decode(clean);
        return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decoded));
    }
}
