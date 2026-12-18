package kg.tulpar.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import kg.tulpar.common.domain.FieldValidationError;

import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProblemDetailResponse(
        String type,
        String title,
        int status,
        String detail,
        String errorCode,
        String traceId,
        Instant timestamp,
        List<FieldValidationError> fieldErrors
) {
}
