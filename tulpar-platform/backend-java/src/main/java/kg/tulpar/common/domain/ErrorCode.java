package kg.tulpar.common.domain;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "validation-error", "Validation Failed"),
    INVALID_KG_PHONE(HttpStatus.BAD_REQUEST, "invalid-kg-phone", "Invalid Kyrgyz Phone Number"),
    OUTSIDE_SERVICE_AREA(HttpStatus.BAD_REQUEST, "outside-service-area", "Outside Bishkek Service Area"),

    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "unauthorized", "Authentication Required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "invalid-credentials", "Invalid Credentials"),
    OTP_INVALID(HttpStatus.UNAUTHORIZED, "otp-invalid", "Invalid OTP Code"),
    OTP_EXPIRED(HttpStatus.UNAUTHORIZED, "otp-expired", "OTP Expired"),
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "refresh-token-invalid", "Invalid Refresh Token"),

    FORBIDDEN(HttpStatus.FORBIDDEN, "forbidden", "Access Denied"),
    ACCOUNT_BLOCKED(HttpStatus.FORBIDDEN, "account-blocked", "Account Blocked or Suspended"),
    WOMEN_OPTION_NOT_ELIGIBLE(HttpStatus.FORBIDDEN, "women-option-not-eligible", "WOMEN Safety Option Not Eligible"),
    DRIVER_NOT_VERIFIED(HttpStatus.FORBIDDEN, "driver-not-verified", "Driver Not Verified"),
    B2B_ORG_MEMBERSHIP_REQUIRED(HttpStatus.FORBIDDEN, "b2b-org-membership-required", "Organization Membership Required"),

    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "resource-not-found", "Resource Not Found"),

    ACTIVE_TRIP_ALREADY_EXISTS(HttpStatus.CONFLICT, "active-trip-already-exists", "Active Trip Already Exists"),
    QUOTE_EXPIRED(HttpStatus.CONFLICT, "quote-expired", "Price Quote Expired"),
    OFFER_EXPIRED_OR_TAKEN(HttpStatus.CONFLICT, "offer-expired-or-taken", "Dispatch Offer Expired or Already Taken"),
    INVALID_TRIP_TRANSITION(HttpStatus.CONFLICT, "invalid-trip-transition", "Invalid Trip State Transition"),
    TRIP_CANCELLATION_THRESHOLD_EXCEEDED(HttpStatus.CONFLICT, "trip-cancellation-threshold-exceeded", "Trip Cancellation Not Allowed"),
    RATING_ALREADY_SUBMITTED(HttpStatus.CONFLICT, "rating-already-submitted", "Rating Already Submitted"),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "idempotency-conflict", "Idempotency Key Conflict"),

    SHARE_LINK_REVOKED_OR_EXPIRED(HttpStatus.GONE, "share-link-revoked-or-expired", "Share Trip Link Revoked or Expired"),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "rate-limit-exceeded", "Rate Limit Exceeded"),
    ROUTING_SERVICE_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "routing-service-unavailable", "Routing Service Unavailable"),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "internal-server-error", "Internal Server Error");

    private static final String ERROR_TYPE_BASE = "https://tulpar.kg/errors/";

    private final HttpStatus httpStatus;
    private final String slug;
    private final String defaultTitle;

    ErrorCode(HttpStatus httpStatus, String slug, String defaultTitle) {
        this.httpStatus = httpStatus;
        this.slug = slug;
        this.defaultTitle = defaultTitle;
    }

    public HttpStatus httpStatus() {
        return httpStatus;
    }

    public String typeUri() {
        return ERROR_TYPE_BASE + slug;
    }

    public String defaultTitle() {
        return defaultTitle;
    }
}
