package kg.tulpar.identity.infrastructure.security;

import jakarta.servlet.DispatcherType;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.infrastructure.TulparProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtTokenService jwtTokenService;
    private final List<SubjectStatusValidator> statusValidators;
    private final ProblemDetailResponseWriter errorWriter;
    private final TulparProperties properties;
    private final boolean openApiEnabled;

    public SecurityConfig(
            JwtTokenService jwtTokenService,
            List<SubjectStatusValidator> statusValidators,
            ProblemDetailResponseWriter errorWriter,
            TulparProperties properties,
            @Value("${springdoc.api-docs.enabled:false}") boolean openApiEnabled
    ) {
        this.jwtTokenService = jwtTokenService;
        this.statusValidators = statusValidators;
        this.errorWriter = errorWriter;
        this.properties = properties;
        this.openApiEnabled = openApiEnabled;
    }

    @Bean
    public static PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    @Order(1)
    public SecurityFilterChain crmSecurityFilterChain(HttpSecurity http) throws Exception {
        var jwtFilter = new JwtBearerAuthenticationFilter(
                JwtTokenService.AUDIENCE_CRM, jwtTokenService, statusValidators, errorWriter);
        http
                .securityMatcher("/api/v1/admin/**")
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsSource(properties.security().crmCorsOrigins())))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/v1/admin/auth/login", "/api/v1/admin/auth/refresh").permitAll()
                        .anyRequest().hasAnyRole("ADMIN", "MANAGER")
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) ->
                                errorWriter.write(res, ErrorCode.UNAUTHORIZED, "Staff authentication required."))
                        .accessDeniedHandler((req, res, e) ->
                                errorWriter.write(res, ErrorCode.FORBIDDEN, "Insufficient staff permissions."))
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        var jwtFilter = new JwtBearerAuthenticationFilter(
                JwtTokenService.AUDIENCE_CRM, jwtTokenService, statusValidators, errorWriter);
        http
                .securityMatcher("/actuator/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().hasRole("ADMIN")
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) ->
                                errorWriter.write(res, ErrorCode.UNAUTHORIZED, "Admin authentication required."))
                        .accessDeniedHandler((req, res, e) ->
                                errorWriter.write(res, ErrorCode.FORBIDDEN, "Admin role required."))
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain sharedGeoSecurityFilterChain(HttpSecurity http) throws Exception {
        var jwtFilter = new JwtBearerAuthenticationFilter(
                Set.of(JwtTokenService.AUDIENCE_CLIENT, JwtTokenService.AUDIENCE_CRM),
                jwtTokenService, statusValidators, errorWriter);
        List<String> combinedOrigins = new ArrayList<>();
        if (properties.security().clientCorsOrigins() != null) {
            combinedOrigins.addAll(properties.security().clientCorsOrigins());
        }
        if (properties.security().crmCorsOrigins() != null) {
            combinedOrigins.addAll(properties.security().crmCorsOrigins());
        }
        http
                .securityMatcher("/api/v1/geo/**", "/api/v1/traffic/tiles/**")
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsSource(combinedOrigins)))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .anyRequest().hasAnyRole("COMMUTER", "DRIVER", "MANAGER", "ADMIN")
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) ->
                                errorWriter.write(res, ErrorCode.UNAUTHORIZED, "Authentication required."))
                        .accessDeniedHandler((req, res, e) ->
                                errorWriter.write(res, ErrorCode.FORBIDDEN, "Access denied."))
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    @Order(4)
    public SecurityFilterChain clientSecurityFilterChain(HttpSecurity http) throws Exception {
        var jwtFilter = new JwtBearerAuthenticationFilter(
                JwtTokenService.AUDIENCE_CLIENT, jwtTokenService, statusValidators, errorWriter);
        http
                .securityMatcher("/**")
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsSource(properties.security().clientCorsOrigins())))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll();
                    auth.requestMatchers(
                            "/api/v1/auth/otp/request",
                            "/api/v1/auth/otp/verify",
                            "/api/v1/auth/refresh",
                            "/api/v1/trips/track/*",
                            "/ws",
                            "/ws/**"
                    ).permitAll();
                    if (openApiEnabled) {
                        auth.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) ->
                                errorWriter.write(res, ErrorCode.UNAUTHORIZED, "Authentication required."))
                        .accessDeniedHandler((req, res, e) ->
                                errorWriter.write(res, ErrorCode.FORBIDDEN, "Access denied."))
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private CorsConfigurationSource corsSource(List<String> origins) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(origins != null ? origins : List.of());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setExposedHeaders(List.of("X-Request-Id", "X-Traffic-Source", "Content-Disposition", "Retry-After", "Date"));
        cfg.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
