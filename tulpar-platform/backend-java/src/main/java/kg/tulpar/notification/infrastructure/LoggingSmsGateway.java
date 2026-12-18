package kg.tulpar.notification.infrastructure;

import jakarta.annotation.PostConstruct;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.notification.domain.SmsGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "tulpar.sms.provider", havingValue = "logging", matchIfMissing = true)
public class LoggingSmsGateway implements SmsGateway {

    private static final Logger log = LoggerFactory.getLogger(LoggingSmsGateway.class);

    private final Environment environment;

    public LoggingSmsGateway(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    void rejectInProduction() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("LoggingSmsGateway MUST NOT be enabled in prod profile");
        }
    }

    @Override
    public void sendOtp(PhoneNumber phone, String otpCode) {
        // Only for dev/test verification; logback redacts sensitive tokens in structured fields.
        log.info("[DEV SMS STUB] Dispatched OTP challenge to {}", maskPhone(phone.e164()));
        log.debug("[DEV SMS STUB] phone={} otp={}", maskPhone(phone.e164()), otpCode);
    }

    private String maskPhone(String e164) {
        return e164.substring(0, 7) + "****" + e164.substring(e164.length() - 2);
    }
}
