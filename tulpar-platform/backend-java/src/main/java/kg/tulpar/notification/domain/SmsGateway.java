package kg.tulpar.notification.domain;

import kg.tulpar.common.domain.PhoneNumber;

public interface SmsGateway {
    void sendOtp(PhoneNumber phone, String otpCode);
}
