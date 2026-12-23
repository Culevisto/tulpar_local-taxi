package kg.tulpar.identity.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;

/**
 * Shared JWT bearer filter parameterized by accepted audiences and subject status validators.
 */
public class JwtBearerAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> SKIP_BEARER_EXACT_PATHS = Set.of(
            "/api/v1/auth/otp/request",
            "/api/v1/auth/otp/verify",
            "/api/v1/auth/refresh",
            "/api/v1/admin/auth/login",
            "/api/v1/admin/auth/refresh"
    );

    private final Set<String> acceptedAudiences;
    private final JwtTokenService jwtTokenService;
    private final List<SubjectStatusValidator> statusValidators;
    private final ProblemDetailResponseWriter errorWriter;

    public JwtBearerAuthenticationFilter(
            String expectedAudience,
            JwtTokenService jwtTokenService,
            List<SubjectStatusValidator> statusValidators,
            ProblemDetailResponseWriter errorWriter
    ) {
        this(Set.of(expectedAudience), jwtTokenService, statusValidators, errorWriter);
    }

    public JwtBearerAuthenticationFilter(
            Set<String> acceptedAudiences,
            JwtTokenService jwtTokenService,
            List<SubjectStatusValidator> statusValidators,
            ProblemDetailResponseWriter errorWriter
    ) {
        this.acceptedAudiences = acceptedAudiences;
        this.jwtTokenService = jwtTokenService;
        this.statusValidators = statusValidators;
        this.errorWriter = errorWriter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI();
        }
        return SKIP_BEARER_EXACT_PATHS.contains(path) || path.startsWith("/api/v1/trips/track/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }
        String rawToken = header.substring(BEARER_PREFIX.length()).trim();
        try {
            AuthenticatedPrincipal principal = jwtTokenService.parseAndValidate(rawToken, acceptedAudiences);
            for (SubjectStatusValidator validator : statusValidators) {
                if (validator.supports(principal.audience())) {
                    validator.validateActive(principal.subjectId(), principal.role());
                }
            }
            var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name()));
            var auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
            SecurityContextHolder.getContext().setAuthentication(auth);
            MDC.put("userId", principal.subjectId().toString());
            MDC.put("role", principal.role().name());
            try {
                filterChain.doFilter(request, response);
            } finally {
                MDC.remove("userId");
                MDC.remove("role");
            }
        } catch (TulparException ex) {
            SecurityContextHolder.clearContext();
            errorWriter.write(response, ex.getErrorCode(), ex.getMessage());
        } catch (RuntimeException ex) {
            SecurityContextHolder.clearContext();
            errorWriter.write(response, ErrorCode.UNAUTHORIZED, "Invalid authentication token.");
        }
    }
}
