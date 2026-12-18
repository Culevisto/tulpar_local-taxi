package kg.tulpar.notification.infrastructure;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.notification.domain.SmsGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "tulpar.sms.provider", havingValue = "http")
public class HttpSmsGateway implements SmsGateway {

    @Override
    public void sendOtp(PhoneNumber phone, String otpCode) {
        throw new TulparException(
                ErrorCode.ROUTING_SERVICE_UNAVAILABLE,
                "External SMS gateway adapter is not configured for production delivery."
        );
    }
}
