package kg.tulpar.common.domain;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Canonical Kyrgyz mobile E.164 phone number (+996XXXXXXXXX).
 */
public record PhoneNumber(String e164) {

    public static final Pattern E164_PATTERN = Pattern.compile("^\\+996[0-9]{9}$");
    public static final List<String> DEFAULT_OPERATOR_PREFIX_LIST = List.of(
            "220", "221", "222", "223", "224", "225", "226", "227",
            "500", "501", "502", "503", "504", "505", "507", "508", "509",
            "550", "551", "552", "553", "554", "555", "556", "557", "558", "559",
            "700", "701", "702", "703", "704", "705", "706", "707", "708", "709",
            "755",
            "770", "771", "772", "773", "774", "775", "776", "777", "778", "779",
            "990", "995", "997", "998", "999"
    );
    public static final Set<String> DEFAULT_OPERATOR_PREFIXES = Set.copyOf(DEFAULT_OPERATOR_PREFIX_LIST);

    public PhoneNumber {
        if (e164 == null || !E164_PATTERN.matcher(e164).matches()) {
            throw invalidPhoneException();
        }
    }

    public static PhoneNumber normalize(String rawInput) {
        return normalize(rawInput, "phone");
    }

    public static PhoneNumber normalize(String rawInput, String fieldName) {
        if (rawInput == null || rawInput.isBlank()) {
            throw invalidPhoneException(fieldName);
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
            throw invalidPhoneException(fieldName);
        }
        if (!E164_PATTERN.matcher(candidate).matches()) {
            throw invalidPhoneException(fieldName);
        }
        return new PhoneNumber(candidate);
    }

    public String operatorPrefix() {
        return e164.substring(4, 7);
    }

    private static TulparException invalidPhoneException() {
        return invalidPhoneException("phone");
    }

    private static TulparException invalidPhoneException(String fieldName) {
        return new TulparException(
                ErrorCode.INVALID_KG_PHONE,
                "Phone number must be a valid Kyrgyz mobile number.",
                List.of(new FieldValidationError(
                        fieldName,
                        ErrorCode.INVALID_KG_PHONE.name(),
                        "Phone number must be a valid Kyrgyz mobile number."
                ))
        );
    }
}
