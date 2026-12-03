package com.veltrix.suite.controller;

import com.veltrix.suite.dto.EcosystemDtos;
import com.veltrix.suite.security.TenantSecurityService;
import com.veltrix.suite.service.EcosystemService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
public class EcosystemController {

    private final EcosystemService ecosystemService;
    private final TenantSecurityService tenantSecurity;

    public EcosystemController(EcosystemService ecosystemService, TenantSecurityService tenantSecurity) {
        this.ecosystemService = ecosystemService;
        this.tenantSecurity = tenantSecurity;
    }

    // ---- Versioned Public/Machine Integration Contract (/api/v1/integrations) ----

    @GetMapping("/api/v1/integrations/contract")
    public ResponseEntity<Map<String, Object>> contract() {
        return ResponseEntity.ok(ecosystemService.contractInfo());
    }

    @PostMapping("/api/v1/integrations/events/inbox")
    public ResponseEntity<Map<String, Object>> receiveInboxEvent(
            @RequestHeader("X-Veltrix-Installation") String installationId,
            @RequestHeader("X-Veltrix-Service-Secret") String serviceSecret,
            @Valid @RequestBody EcosystemDtos.PublishEventRequest request) {
        return ResponseEntity.ok(ecosystemService.receiveInboxEvent(installationId, serviceSecret, request));
    }

    @GetMapping("/api/v1/integrations/events/outbox")
    public ResponseEntity<Map<String, Object>> readOutbox(
            @RequestHeader("X-Veltrix-Installation") String installationId,
            @RequestHeader("X-Veltrix-Service-Secret") String serviceSecret) {
        return ResponseEntity.ok(Map.of("events", ecosystemService.readOutbox(installationId, serviceSecret)));
    }

    // ---- Tenant-Scoped Ecosystem Admin Endpoints ----

    @GetMapping({"/organizations/{organizationId}/ecosystem/connections", "/api/organizations/{organizationId}/ecosystem/connections"})
    public ResponseEntity<Map<String, Object>> listConnections(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:read");
        return ResponseEntity.ok(Map.of("connections", ecosystemService.listConnections(organizationId)));
    }

    @PostMapping({"/organizations/{organizationId}/ecosystem/connections", "/api/organizations/{organizationId}/ecosystem/connections"})
    public ResponseEntity<Map<String, Object>> connectApp(
            @PathVariable String organizationId,
            @Valid @RequestBody EcosystemDtos.ConnectAppRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ecosystemService.connectApp(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping({"/organizations/{organizationId}/ecosystem/connections/{connectionId}/rotate-secret",
            "/api/organizations/{organizationId}/ecosystem/connections/{connectionId}/rotate-secret"})
    public ResponseEntity<Map<String, Object>> rotateSecret(
            @PathVariable String organizationId,
            @PathVariable String connectionId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(ecosystemService.rotateSecret(
                organizationId, connectionId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @PostMapping({"/organizations/{organizationId}/ecosystem/connections/{connectionId}/disconnect",
            "/api/organizations/{organizationId}/ecosystem/connections/{connectionId}/disconnect"})
    public ResponseEntity<EcosystemDtos.AppConnectionView> disconnect(
            @PathVariable String organizationId,
            @PathVariable String connectionId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(ecosystemService.disconnect(
                organizationId, connectionId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @PostMapping({"/organizations/{organizationId}/ecosystem/connections/{connectionId}/health",
            "/api/organizations/{organizationId}/ecosystem/connections/{connectionId}/health"})
    public ResponseEntity<EcosystemDtos.AppConnectionView> reportHealth(
            @PathVariable String organizationId,
            @PathVariable String connectionId,
            @Valid @RequestBody EcosystemDtos.ReportHealthRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(ecosystemService.reportHealth(
                organizationId, connectionId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping({"/organizations/{organizationId}/ecosystem/events/outbox",
            "/api/organizations/{organizationId}/ecosystem/events/outbox"})
    public ResponseEntity<?> publishOutbox(
            @PathVariable String organizationId,
            @Valid @RequestBody EcosystemDtos.PublishEventRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ecosystemService.publishOutboxEvent(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @GetMapping({"/organizations/{organizationId}/ecosystem/dlq", "/api/organizations/{organizationId}/ecosystem/dlq"})
    public ResponseEntity<Map<String, Object>> listDlq(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:read");
        return ResponseEntity.ok(Map.of("events", ecosystemService.listDlq(organizationId)));
    }

    @PostMapping({"/organizations/{organizationId}/ecosystem/dlq/{eventRecordId}/replay",
            "/api/organizations/{organizationId}/ecosystem/dlq/{eventRecordId}/replay"})
    public ResponseEntity<?> replayDlq(
            @PathVariable String organizationId,
            @PathVariable String eventRecordId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(ecosystemService.replayDlqEvent(
                organizationId, eventRecordId, ctx.user().getId(), ctx.user().getEmail()));
    }
}
