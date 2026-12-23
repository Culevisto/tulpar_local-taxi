package kg.tulpar.identity.domain;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TulparException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

@Service
public class PhoneValidationService {

    private static final PhoneNumberUtil PHONE_UTIL = PhoneNumberUtil.getInstance();

    private final AllowedPhonePrefixProvider prefixProvider;

    public PhoneValidationService(AllowedPhonePrefixProvider prefixProvider) {
        this.prefixProvider = prefixProvider;
    }

    public PhoneNumber normalizeAndValidate(String rawPhone) {
        PhoneNumber normalized = PhoneNumber.normalize(rawPhone);
        validateWithLibPhoneNumber(normalized);
        validatePrefixAllowlist(normalized);
        return normalized;
    }

    private void validateWithLibPhoneNumber(PhoneNumber phone) {
        try {
            Phonenumber.PhoneNumber parsed = PHONE_UTIL.parse(phone.e164(), "KG");
            if (!PHONE_UTIL.isValidNumberForRegion(parsed, "KG")) {
                throw invalidKgPhone("Phone number failed Kyrgyz numbering validation.");
            }
        } catch (NumberParseException ex) {
            throw invalidKgPhone("Phone number must be a valid Kyrgyz mobile number.");
        }
    }

    private void validatePrefixAllowlist(PhoneNumber phone) {
        Set<String> allowed = prefixProvider.allowedPrefixes();
        if (!allowed.contains(phone.operatorPrefix())) {
            throw invalidKgPhone("Mobile operator prefix '" + phone.operatorPrefix() + "' is not allowed.");
        }
    }

    private TulparException invalidKgPhone(String message) {
        return new TulparException(
                ErrorCode.INVALID_KG_PHONE,
                message,
                List.of(new FieldValidationError("phone", ErrorCode.INVALID_KG_PHONE.name(), message))
        );
    }
}
