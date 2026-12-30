package kg.tulpar.common.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "tulpar")
public record TulparProperties(
        String mlServiceUrl,
        String publicTrackBaseUrl,
        SecurityProperties security,
        SmsProperties sms,
        GeoProperties geo
) {
    public record SecurityProperties(
            String jwtSecret,
            String jwtPrivateKeyPem,
            String jwtPublicKeyPem,
            long accessTokenTtlSeconds,
            long refreshTokenTtlDays,
            long refreshTokenGraceSeconds,
            String otpPepper,
            List<String> clientCorsOrigins,
            List<String> crmCorsOrigins
    ) {
    }

    public record SmsProperties(String provider) {
    }

    public record GeoProperties(String tomtomApiKey, String nominatimUserAgent) {
    }
}
