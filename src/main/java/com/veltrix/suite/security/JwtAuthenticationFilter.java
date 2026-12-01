package com.veltrix.suite.security;

import com.veltrix.suite.model.UserSession;
import com.veltrix.suite.repository.UserSessionRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String ATTR_TOKEN_ID = "veltrix.tokenId";
    public static final String ATTR_SESSION_ID = "veltrix.sessionId";

    private final JwtUtils jwtUtils;
    private final UserDetailsServiceImpl userDetailsService;
    private final UserSessionRepository sessionRepository;

    public JwtAuthenticationFilter(
            JwtUtils jwtUtils,
            UserDetailsServiceImpl userDetailsService,
            UserSessionRepository sessionRepository) {
        this.jwtUtils = jwtUtils;
        this.userDetailsService = userDetailsService;
        this.sessionRepository = sessionRepository;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        try {
            String jwt = parseJwt(request);
            if (jwt != null && jwtUtils.validateToken(jwt)) {
                String tokenId = jwtUtils.getTokenIdFromToken(jwt);
                if (tokenId == null || tokenId.isBlank()) {
                    filterChain.doFilter(request, response);
                    return;
                }

                // Verify session exists and has not been revoked (ACC-02-CA03, ACC-06-CA01)
                Optional<UserSession> sessionOpt = sessionRepository.findByTokenId(tokenId);
                if (sessionOpt.isEmpty() || !sessionOpt.get().isActive()) {
                    filterChain.doFilter(request, response);
                    return;
                }

                String username = jwtUtils.getUsernameFromToken(jwt);
                UserDetails userDetails = userDetailsService.loadUserByUsername(username);

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                userDetails,
                                null,
                                userDetails.getAuthorities()
                        );
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);

                request.setAttribute(ATTR_TOKEN_ID, tokenId);
                request.setAttribute(ATTR_SESSION_ID, sessionOpt.get().getId());
            }
        } catch (Exception e) {
            logger.debug("Token JWT rechazado o sesión inactiva");
        }

        filterChain.doFilter(request, response);
    }

    private String parseJwt(HttpServletRequest request) {
        String headerAuth = request.getHeader("Authorization");
        if (StringUtils.hasText(headerAuth) && headerAuth.startsWith("Bearer ")) {
            return headerAuth.substring(7);
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if ("veltrix_session".equals(cookie.getName()) && StringUtils.hasText(cookie.getValue())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }
}
