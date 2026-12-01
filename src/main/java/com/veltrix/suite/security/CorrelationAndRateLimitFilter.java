package com.veltrix.suite.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Adds X-Correlation-Id header & MDC plus basic per-IP fixed-window rate limiting (SEC-02).
 */
@Component
public class CorrelationAndRateLimitFilter extends OncePerRequestFilter {

    private final int ipLimitPerMin;
    private final Map<String, WindowCounter> counters = new ConcurrentHashMap<>();

    private static class WindowCounter {
        long windowMinute;
        final AtomicInteger count = new AtomicInteger(0);
        WindowCounter(long windowMinute) { this.windowMinute = windowMinute; }
    }

    public CorrelationAndRateLimitFilter(@Value("${veltrix.rate-limit.ip-per-minute:1200}") int ipLimitPerMin) {
        this.ipLimitPerMin = ipLimitPerMin;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        String correlationId = request.getHeader("X-Correlation-Id");
        if (correlationId == null || correlationId.isBlank() || correlationId.length() > 64) {
            correlationId = UUID.randomUUID().toString();
        }
        MDC.put("correlationId", correlationId);
        response.setHeader("X-Correlation-Id", correlationId);

        String ip = request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
        long minute = System.currentTimeMillis() / 60_000L;
        WindowCounter counter = counters.compute(ip, (k, existing) -> {
            if (existing == null || existing.windowMinute != minute) {
                return new WindowCounter(minute);
            }
            return existing;
        });

        if (counter.count.incrementAndGet() > ipLimitPerMin) {
            response.setStatus(429);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Demasiadas solicitudes. Intenta nuevamente en un minuto.\",\"code\":\"RATE_LIMITED\"}");
            MDC.remove("correlationId");
            return;
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove("correlationId");
        }
    }
}
