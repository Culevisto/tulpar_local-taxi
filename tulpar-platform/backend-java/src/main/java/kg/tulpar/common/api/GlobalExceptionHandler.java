package kg.tulpar.common.api;

import jakarta.validation.ConstraintViolationException;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final TimeProvider timeProvider;

    public GlobalExceptionHandler(TimeProvider timeProvider) {
        this.timeProvider = timeProvider;
    }

    @ExceptionHandler(TulparException.class)
    public ResponseEntity<ProblemDetailResponse> handleTulparException(TulparException ex) {
        ErrorCode code = ex.getErrorCode();
        List<FieldValidationError> fields = isValidationStatus(code) && !ex.getFieldErrors().isEmpty()
                ? ex.getFieldErrors()
                : null;
        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (ex.getRetryAfterSeconds() != null && ex.getRetryAfterSeconds() > 0) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(buildProblem(code, ex.getMessage(), fields));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetailResponse> handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        List<FieldValidationError> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(this::toFieldError)
                .toList();
        return problemResponse(ErrorCode.VALIDATION_ERROR, "Request validation failed.", fields);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetailResponse> handleMethodValidation(HandlerMethodValidationException ex) {
        List<FieldValidationError> fields = ex.getAllErrors().stream()
                .map(err -> new FieldValidationError(
                        err instanceof FieldError fe ? fe.getField() : "request",
                        ErrorCode.VALIDATION_ERROR.name(),
                        err.getDefaultMessage() != null ? err.getDefaultMessage() : "Invalid value"
                ))
                .toList();
        return problemResponse(ErrorCode.VALIDATION_ERROR, "Request validation failed.", fields);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetailResponse> handleConstraintViolation(ConstraintViolationException ex) {
        List<FieldValidationError> fields = ex.getConstraintViolations().stream()
                .map(v -> new FieldValidationError(
                        v.getPropertyPath().toString(),
                        ErrorCode.VALIDATION_ERROR.name(),
                        v.getMessage()
                ))
                .toList();
        return problemResponse(ErrorCode.VALIDATION_ERROR, "Request validation failed.", fields);
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetailResponse> handleMalformedRequest(Exception ex) {
        String detail = switch (ex) {
            case MissingServletRequestParameterException missing ->
                    "Missing required query parameter: " + missing.getParameterName();
            case MissingRequestHeaderException missingHeader ->
                    "Missing required header: " + missingHeader.getHeaderName();
            case MethodArgumentTypeMismatchException mismatch ->
                    "Invalid value for parameter: " + mismatch.getName();
            default -> "Malformed JSON request payload.";
        };
        return problemResponse(ErrorCode.VALIDATION_ERROR, detail, List.of());
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetailResponse> handleAuthenticationException(AuthenticationException ex) {
        return problemResponse(ErrorCode.UNAUTHORIZED, "Authentication required or invalid credentials.", null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetailResponse> handleAccessDeniedException(AccessDeniedException ex) {
        return problemResponse(ErrorCode.FORBIDDEN, "Insufficient permissions for this resource.", null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetailResponse> handleDataIntegrity(DataIntegrityViolationException ex) {
        String msg = ex.getMostSpecificCause() != null
                ? ex.getMostSpecificCause().getMessage().toLowerCase(Locale.ROOT)
                : "";
        if (msg.contains("ux_trips_active_commuter") || msg.contains("ux_trips_active_driver")) {
            return problemResponse(ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS, "An active trip already exists.", null);
        }
        if (msg.contains("ux_offers_pending_driver")) {
            return problemResponse(ErrorCode.OFFER_EXPIRED_OR_TAKEN, "Dispatch offer conflict.", null);
        }
        if (msg.contains("ratings") && msg.contains("trip_id")) {
            return problemResponse(ErrorCode.RATING_ALREADY_SUBMITTED, "Rating already submitted for this trip.", null);
        }
        log.warn("Unhandled data integrity violation", ex);
        return problemResponse(ErrorCode.VALIDATION_ERROR, "Request conflicts with existing data constraints.", null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetailResponse> handleUnexpected(Exception ex) {
        log.error("Unhandled unexpected exception", ex);
        return problemResponse(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected internal error occurred.", null);
    }

    private ResponseEntity<ProblemDetailResponse> problemResponse(
            ErrorCode code,
            String detail,
            List<FieldValidationError> fields
    ) {
        List<FieldValidationError> normalizedFields =
                isValidationStatus(code) && fields != null && !fields.isEmpty() ? fields : null;
        return ResponseEntity
                .status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(buildProblem(code, detail, normalizedFields));
    }

    private ProblemDetailResponse buildProblem(
            ErrorCode code,
            String detail,
            List<FieldValidationError> fieldErrors
    ) {
        return new ProblemDetailResponse(
                code.typeUri(),
                code.defaultTitle(),
                code.httpStatus().value(),
                detail,
                code.name(),
                resolveTraceId(),
                timeProvider.now(),
                fieldErrors
        );
    }

    private FieldValidationError toFieldError(FieldError fe) {
        return new FieldValidationError(
                fe.getField(),
                ErrorCode.VALIDATION_ERROR.name(),
                fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Invalid value"
        );
    }

    private boolean isValidationStatus(ErrorCode code) {
        int value = code.httpStatus().value();
        return value == 400 || value == 422;
    }

    private String resolveTraceId() {
        String mdc = MDC.get(RequestCorrelationFilter.MDC_TRACE_ID);
        return (mdc != null && !mdc.isBlank()) ? mdc : UUID.randomUUID().toString();
    }
}
