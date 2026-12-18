package kg.tulpar.common.domain;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Canonical Kyrgyz mobile E.164 phone number (+996XXXXXXXXX).
 */
public record PhoneNumber(String e164) {

    public static final Pattern E164_PATTERN = Pattern.compile("^\\+996[0-9]{9}$");

    public PhoneNumber {
        if (e164 == null || !E164_PATTERN.matcher(e164).matches()) {
            throw invalidPhoneException();
        }
    }

    public static PhoneNumber normalize(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            throw invalidPhoneException();
        }
        String stripped = rawInput.replaceAll("[\\s\\-()]", "");
        String candidate;
        if (stripped.startsWith("+996")) {
            candidate = stripped;
        } else if (stripped.startsWith("996") && stripped.length() == 12) {
            candidate = "+" + stripped;
        } else if (stripped.startsWith("0") && stripped.length() == 10) {
            candidate = "+996" + stripped.substring(1);
        } else {
            throw invalidPhoneException();
        }
        return new PhoneNumber(candidate);
    }

    public String operatorPrefix() {
        return e164.substring(4, 7);
    }

    private static TulparException invalidPhoneException() {
        return new TulparException(
                ErrorCode.INVALID_KG_PHONE,
                "Phone number must be a valid Kyrgyz mobile number.",
                List.of(new FieldValidationError(
                        "phone",
                        ErrorCode.INVALID_KG_PHONE.name(),
                        "Phone number must be a valid Kyrgyz mobile number."
                ))
        );
    }
}
