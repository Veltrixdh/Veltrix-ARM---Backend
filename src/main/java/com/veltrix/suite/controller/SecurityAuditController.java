package com.veltrix.suite.controller;

import com.veltrix.suite.model.AuditLog;
import com.veltrix.suite.repository.AuditLogRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}/security", "/api/organizations/{organizationId}/security"})
public class SecurityAuditController {

    private final AuditLogRepository auditLogRepository;

    public SecurityAuditController(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @GetMapping("/audit")
    public ResponseEntity<Map<String, Object>> getAuditEvents(@PathVariable String organizationId) {
        List<AuditLog> events = auditLogRepository.findByOrganizationIdOrderByTimestampDesc(organizationId);
        return ResponseEntity.ok(Map.of("events", events));
    }
}
