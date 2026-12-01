package com.veltrix.suite.controller;

import com.veltrix.suite.dto.AuthDtos.*;
import com.veltrix.suite.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/auth", "/api/auth"})
public class AuthController {

    private final AuthService authService;
    private final boolean secureCookie;

    public AuthController(
            AuthService authService,
            @Value("${veltrix.environment:dev}") String environment) {
        this.authService = authService;
        this.secureCookie = "prod".equalsIgnoreCase(environment);
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(
            @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        Map<String, Object> result = authService.register(request, httpRequest);
        if (result.get("session") instanceof AuthResponseDto session && session.token() != null) {
            setSessionCookie(httpResponse, session.token());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @PostMapping("/verify")
    public ResponseEntity<Map<String, Object>> verifyEmail(
            @RequestBody Map<String, String> body,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        Map<String, Object> result = authService.verifyEmail(body.get("token"), httpRequest);
        if (result.get("token") instanceof String token) {
            setSessionCookie(httpResponse, token);
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/verify/resend")
    public ResponseEntity<Map<String, String>> resendVerification(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(authService.resendVerification(body.get("email")));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        Object result = authService.login(request, httpRequest);
        if (result instanceof AuthResponseDto session && session.token() != null) {
            setSessionCookie(httpResponse, session.token());
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/google")
    public ResponseEntity<AuthResponseDto> googleLogin(
            @RequestBody Map<String, Object> body,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        AuthResponseDto session = authService.googleLogin(body, httpRequest);
        if (session.token() != null) {
            setSessionCookie(httpResponse, session.token());
        }
        return ResponseEntity.ok(session);
    }

    @GetMapping("/me")
    public ResponseEntity<AuthResponseDto> getCurrentUser() {
        return ResponseEntity.ok(authService.getCurrentSession());
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        authService.logout(httpRequest);
        SecurityContextHolder.clearContext();
        clearSessionCookie(httpResponse);
        return ResponseEntity.ok(Map.of("message", "Sesión finalizada exitosamente"));
    }

    @PostMapping("/recovery/request")
    public ResponseEntity<Map<String, String>> requestRecovery(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(authService.requestPasswordRecovery(body.get("email")));
    }

    @PostMapping("/recovery/confirm")
    public ResponseEntity<Map<String, String>> confirmRecovery(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(authService.confirmPasswordRecovery(body.get("token"), body.get("password")));
    }

    @GetMapping("/mfa")
    public ResponseEntity<MfaStatusDto> getMfaStatus() {
        return ResponseEntity.ok(authService.getMfaStatus());
    }

    @PostMapping("/mfa/setup")
    public ResponseEntity<Map<String, String>> startMfaSetup() {
        return ResponseEntity.ok(authService.startMfaSetup());
    }

    @PostMapping("/mfa/enable")
    public ResponseEntity<Map<String, Object>> enableMfa(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(authService.enableMfa(body.get("code")));
    }

    @PostMapping("/mfa/verify")
    public ResponseEntity<AuthResponseDto> verifyMfa(
            @RequestBody Map<String, String> body,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        AuthResponseDto session = authService.verifyMfaChallenge(body.get("challenge"), body.get("code"), httpRequest);
        if (session.token() != null) {
            setSessionCookie(httpResponse, session.token());
        }
        return ResponseEntity.ok(session);
    }

    @PostMapping("/mfa/backup-codes")
    public ResponseEntity<Map<String, Object>> regenerateBackupCodes(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(authService.regenerateBackupCodes(body.get("code")));
    }

    @PostMapping("/mfa/disable")
    public ResponseEntity<Void> disableMfa(@RequestBody Map<String, String> body) {
        authService.disableMfa(body.get("password"), body.get("code"));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/sessions")
    public ResponseEntity<Map<String, List<AccountSessionDto>>> listSessions(HttpServletRequest httpRequest) {
        return ResponseEntity.ok(Map.of("sessions", authService.listOwnSessions(httpRequest)));
    }

    @DeleteMapping("/sessions/{id}")
    public ResponseEntity<Void> revokeSession(@PathVariable String id) {
        authService.revokeOwnSession(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sessions/revoke-others")
    public ResponseEntity<Map<String, Integer>> revokeOtherSessions(HttpServletRequest httpRequest) {
        return ResponseEntity.ok(authService.revokeOtherSessions(httpRequest));
    }

    @PostMapping("/password")
    public ResponseEntity<Map<String, Integer>> changePassword(
            @RequestBody Map<String, String> body,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(authService.changePassword(
                body.get("currentPassword"),
                body.get("newPassword"),
                httpRequest
        ));
    }

    @PostMapping("/account/delete")
    public ResponseEntity<Void> deleteAccount(@RequestBody Map<String, String> body, HttpServletResponse httpResponse) {
        authService.deleteOwnAccount(body.get("password"));
        SecurityContextHolder.clearContext();
        clearSessionCookie(httpResponse);
        return ResponseEntity.noContent().build();
    }

    private void setSessionCookie(HttpServletResponse response, String token) {
        ResponseCookie cookie = ResponseCookie.from("veltrix_session", token)
                .httpOnly(true)
                .secure(secureCookie)
                .path("/")
                .sameSite("Lax")
                .maxAge(Duration.ofHours(24))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearSessionCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from("veltrix_session", "")
                .httpOnly(true)
                .secure(secureCookie)
                .path("/")
                .sameSite("Lax")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
