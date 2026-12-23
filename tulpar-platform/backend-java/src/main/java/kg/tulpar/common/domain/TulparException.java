package kg.tulpar.common.domain;

import java.util.List;
import java.util.Objects;

public class TulparException extends RuntimeException {

    private final ErrorCode errorCode;
    private final List<FieldValidationError> fieldErrors;
    private final Long retryAfterSeconds;

    public TulparException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, List.of(), null);
    }

    public TulparException(ErrorCode errorCode, String detail, List<FieldValidationError> fieldErrors) {
        this(errorCode, detail, fieldErrors, null);
    }

    public TulparException(ErrorCode errorCode, String detail, Long retryAfterSeconds) {
        this(errorCode, detail, List.of(), retryAfterSeconds);
    }

    private TulparException(
            ErrorCode errorCode,
            String detail,
            List<FieldValidationError> fieldErrors,
            Long retryAfterSeconds
    ) {
        super(detail);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public List<FieldValidationError> getFieldErrors() {
        return fieldErrors;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
