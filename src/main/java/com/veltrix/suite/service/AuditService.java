package com.veltrix.suite.service;

import com.veltrix.suite.model.AuditLog;
import com.veltrix.suite.repository.AuditLogRepository;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Centralized sanitized audit logging service (SEC-01).
 * Strips passwords, tokens, bearer secrets and TOTP secrets before persisting.
 */
@Service
public class AuditService {

    private static final Pattern SECRET_PATTERN = Pattern.compile(
            "(?i)(password|passwd|secret|token|bearer|authorization|otp|totp|backup_code)\\s*[:=]\\s*[^,;\\s}\"]+"
    );

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public void record(String organizationId, String actorId, String actorEmail, String action,
                       String resource, String targetId, String outcome, String details) {
        String orgId = (organizationId != null && !organizationId.isBlank()) ? organizationId : "system";
        String email = (actorEmail != null && !actorEmail.isBlank()) ? actorEmail : "system";
        String id = "aud_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String correlationId = MDC.get("correlationId");
        String sanitized = sanitize(details);
        auditLogRepository.save(new AuditLog(id, orgId, actorId, email, action, resource, targetId, outcome, correlationId, sanitized));
    }

    public void recordSuccess(String orgId, String actorId, String actorEmail, String action, String resource, String targetId, String details) {
        record(orgId, actorId, actorEmail, action, resource, targetId, "success", details);
    }

    public void recordDenied(String orgId, String actorId, String actorEmail, String action, String resource, String targetId, String details) {
        record(orgId, actorId, actorEmail, action, resource, targetId, "denied", details);
    }

    public void recordFailed(String orgId, String actorId, String actorEmail, String action, String resource, String targetId, String details) {
        record(orgId, actorId, actorEmail, action, resource, targetId, "failed", details);
    }

    public static String sanitize(String input) {
        if (input == null) return null;
        String redacted = SECRET_PATTERN.matcher(input).replaceAll("$1=[REDACTED]");
        if (redacted.length() > 1500) {
            return redacted.substring(0, 1500);
        }
        return redacted;
    }
}
