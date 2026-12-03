package com.veltrix.suite.controller;

import com.veltrix.suite.dto.IntegrationDtos;
import com.veltrix.suite.security.TenantSecurityService;
import com.veltrix.suite.service.IntegrationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class IntegrationController {

    private final IntegrationService integrationService;
    private final TenantSecurityService tenantSecurity;

    public IntegrationController(IntegrationService integrationService, TenantSecurityService tenantSecurity) {
        this.integrationService = integrationService;
        this.tenantSecurity = tenantSecurity;
    }

    @GetMapping("/integrations")
    public ResponseEntity<Map<String, Object>> listIntegrations(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:read");
        return ResponseEntity.ok(Map.of("integrations", integrationService.list(organizationId)));
    }

    @PostMapping("/integrations")
    public ResponseEntity<IntegrationDtos.IntegrationView> createIntegration(
            @PathVariable String organizationId,
            @Valid @RequestBody IntegrationDtos.UpsertIntegrationRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(integrationService.create(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping("/integrations/{integrationId}/test")
    public ResponseEntity<Map<String, Object>> testIntegration(
            @PathVariable String organizationId,
            @PathVariable String integrationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(integrationService.testConnection(
                organizationId, integrationId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @PostMapping("/integrations/{integrationId}/disconnect")
    public ResponseEntity<IntegrationDtos.IntegrationView> disconnectIntegration(
            @PathVariable String organizationId,
            @PathVariable String integrationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(integrationService.disconnect(
                organizationId, integrationId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @GetMapping("/webhooks")
    public ResponseEntity<Map<String, Object>> listWebhooks(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:read");
        return ResponseEntity.ok(Map.of("webhooks", integrationService.listWebhooks(organizationId)));
    }

    @PostMapping("/webhooks/inbound")
    public ResponseEntity<Map<String, Object>> receiveInboundWebhook(
            @PathVariable String organizationId,
            @RequestHeader("X-Veltrix-Integration-Id") String integrationId,
            @RequestHeader("X-Veltrix-Event-Id") String eventId,
            @RequestHeader(value = "X-Veltrix-Event-Type", required = false) String eventType,
            @RequestHeader("X-Veltrix-Timestamp") String timestamp,
            @RequestHeader("X-Veltrix-Signature") String signature,
            @RequestBody(required = false) String rawBody) {
        return ResponseEntity.ok(integrationService.receiveInboundWebhook(
                organizationId, integrationId, eventId, eventType, timestamp, signature, rawBody));
    }

    @PostMapping("/webhooks/outbound")
    public ResponseEntity<?> queueOutboundWebhook(
            @PathVariable String organizationId,
            @Valid @RequestBody IntegrationDtos.OutboundWebhookRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(integrationService.queueOutboundWebhook(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping("/webhooks/{webhookId}/retry")
    public ResponseEntity<?> retryWebhook(
            @PathVariable String organizationId,
            @PathVariable String webhookId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:write");
        return ResponseEntity.ok(integrationService.retryWebhook(
                organizationId, webhookId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @PostMapping("/integrations/import/leads-csv")
    public ResponseEntity<Map<String, Object>> importLeadsCsv(
            @PathVariable String organizationId,
            @Valid @RequestBody IntegrationDtos.CsvImportRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        return ResponseEntity.ok(integrationService.importLeadsCsv(
                organizationId, ctx.user().getId(), ctx.user().getEmail(), request.csvContent()));
    }
}
