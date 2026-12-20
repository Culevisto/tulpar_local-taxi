package kg.tulpar.common.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.TulparException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = GlobalExceptionHandlerTest.TestController.class,
        excludeAutoConfiguration = {
                SecurityAutoConfiguration.class,
                OAuth2ResourceServerAutoConfiguration.class
        }
)
@Import({
        GlobalExceptionHandlerTest.TestController.class,
        GlobalExceptionHandler.class,
        RequestCorrelationFilter.class,
        SystemTimeProvider.class
})
class GlobalExceptionHandlerTest {

    @Autowired
    private MockMvc mockMvc;

    @RestController
    static class TestController {
        record SampleBody(@NotBlank String phone) {
        }

        @PostMapping("/test/validate")
        void validate(@Valid @RequestBody SampleBody body) {
        }

        @GetMapping("/test/conflict")
        void conflict() {
            throw new TulparException(
                    ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED,
                    "Trip has already covered 54.2% of the planned route distance."
            );
        }

        @GetMapping("/test/rate-limit")
        void rateLimit() {
            throw new TulparException(ErrorCode.RATE_LIMIT_EXCEEDED, "Too many OTP requests.", 45L);
        }

        @GetMapping("/test/boom")
        void boom() {
            throw new IllegalStateException("secret internal database detail");
        }
    }

    @Test
    void returnsRfc7807WithFieldErrorsOnValidationFailure() throws Exception {
        String requestId = UUID.randomUUID().toString();
        mockMvc.perform(post("/test/validate")
                        .header(RequestCorrelationFilter.REQUEST_ID_HEADER, requestId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(RequestCorrelationFilter.REQUEST_ID_HEADER, requestId))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://tulpar.kg/errors/validation-error"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.traceId").value(requestId))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("phone"));
    }

    @Test
    void omitsFieldErrorsOnNonValidationConflicts() throws Exception {
        mockMvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("TRIP_CANCELLATION_THRESHOLD_EXCEEDED"))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist());
    }

    @Test
    void includesRetryAfterHeaderOnRateLimit() throws Exception {
        mockMvc.perform(get("/test/rate-limit"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "45"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void masksInternalErrorDetailsOn500() throws Exception {
        mockMvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.detail").value("An unexpected internal error occurred."));
    }

    @Test
    void handlesNotFoundMethodNotAllowedAndUnsupportedMediaTypeAsRfc7807() throws Exception {
        mockMvc.perform(get("/test/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        mockMvc.perform(get("/test/validate"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405));

        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("plain"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(415));
    }
}
