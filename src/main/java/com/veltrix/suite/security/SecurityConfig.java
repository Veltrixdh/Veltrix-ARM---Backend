package com.veltrix.suite.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Hardened deny-by-default security configuration (SEC-02).
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final UserDetailsServiceImpl userDetailsService;
    private final AuthEntryPointJwt unauthorizedHandler;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final CorrelationAndRateLimitFilter correlationAndRateLimitFilter;

    @Value("${cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private String allowedOrigins;

    @Value("${spring.h2.console.enabled:false}")
    private boolean h2ConsoleEnabled;

    @Value("${veltrix.environment:dev}")
    private String environment;

    public SecurityConfig(
            UserDetailsServiceImpl userDetailsService,
            AuthEntryPointJwt unauthorizedHandler,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            CorrelationAndRateLimitFilter correlationAndRateLimitFilter) {
        this.userDetailsService = userDetailsService;
        this.unauthorizedHandler = unauthorizedHandler;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.correlationAndRateLimitFilter = correlationAndRateLimitFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider authProvider = new DaoAuthenticationProvider();
        authProvider.setUserDetailsService(userDetailsService);
        authProvider.setPasswordEncoder(passwordEncoder());
        return authProvider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        java.util.List<String> patterns = new java.util.ArrayList<>(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList());
        if (!patterns.contains("https://veltrix-arm-ten.vercel.app")) {
            patterns.add("https://veltrix-arm-ten.vercel.app");
        }
        if (!"prod".equalsIgnoreCase(environment) && !patterns.contains("https://*.vercel.app")) {
            patterns.add("https://*.vercel.app");
        }
        configuration.setAllowedOriginPatterns(patterns);
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "HEAD"));
        configuration.setAllowedHeaders(Arrays.asList(
                "Authorization", "Content-Type", "X-Requested-With", "Accept", "Origin", "X-Correlation-Id"
        ));
        configuration.setExposedHeaders(Arrays.asList("Authorization", "Content-Disposition", "X-Correlation-Id"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        boolean allowH2 = h2ConsoleEnabled && !"prod".equalsIgnoreCase(environment);

        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(AbstractHttpConfigurer::disable)
            .exceptionHandling(exception -> exception.authenticationEntryPoint(unauthorizedHandler))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(headers -> {
                headers.contentTypeOptions(c -> {});
                headers.frameOptions(allowH2 ? HeadersConfigurer.FrameOptionsConfig::sameOrigin : HeadersConfigurer.FrameOptionsConfig::deny);
            })
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
                // Strictly necessary public endpoints only (SEC-02-CA01)
                auth.requestMatchers(
                        HttpMethod.POST,
                        "/auth/login", "/api/auth/login",
                        "/auth/register", "/api/auth/register",
                        "/auth/verify", "/api/auth/verify",
                        "/auth/verify/resend", "/api/auth/verify/resend",
                        "/auth/google", "/api/auth/google",
                        "/auth/mfa/verify", "/api/auth/mfa/verify",
                        "/auth/recovery/request", "/api/auth/recovery/request",
                        "/auth/recovery/confirm", "/api/auth/recovery/confirm",
                        "/invitations/accept", "/api/invitations/accept"
                ).permitAll();
                auth.requestMatchers(
                        HttpMethod.GET,
                        "/health", "/api/health",
                        "/actuator/health", "/actuator/health/**",
                        "/legal/documents", "/api/legal/documents",
                        "/invitations/*", "/api/invitations/*",
                        "/api/v1/integrations/contract"
                ).permitAll();
                // Service-token and HMAC-verified machine endpoints (validated explicitly in service layer)
                auth.requestMatchers(
                        HttpMethod.POST,
                        "/organizations/*/webhooks/inbound",
                        "/api/organizations/*/webhooks/inbound",
                        "/api/v1/integrations/events/inbox"
                ).permitAll();
                auth.requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/integrations/events/outbox"
                ).permitAll();
                if (!"prod".equalsIgnoreCase(environment)) {
                    auth.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
                }
                if (allowH2) {
                    auth.requestMatchers("/h2-console/**").permitAll();
                }
                // Deny-by-default for everything else
                auth.anyRequest().authenticated();
            });

        http.authenticationProvider(authenticationProvider());
        http.addFilterBefore(correlationAndRateLimitFilter, UsernamePasswordAuthenticationFilter.class);
        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
