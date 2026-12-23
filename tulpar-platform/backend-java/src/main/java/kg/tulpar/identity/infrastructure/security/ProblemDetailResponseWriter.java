package kg.tulpar.identity.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import kg.tulpar.common.api.ProblemDetailResponse;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Component
public class ProblemDetailResponseWriter {

    private final ObjectMapper objectMapper;
    private final TimeProvider timeProvider;

    public ProblemDetailResponseWriter(ObjectMapper objectMapper, TimeProvider timeProvider) {
        this.objectMapper = objectMapper;
        this.timeProvider = timeProvider;
    }

    public void write(HttpServletResponse response, ErrorCode code, String detail) throws IOException {
        String traceId = MDC.get(RequestCorrelationFilter.MDC_TRACE_ID);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
        }
        ProblemDetailResponse body = new ProblemDetailResponse(
                code.typeUri(),
                code.defaultTitle(),
                code.httpStatus().value(),
                detail,
                code.name(),
                traceId,
                timeProvider.now(),
                null
        );
        response.setStatus(code.httpStatus().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
