package com.veltrix.suite.controller;

import com.veltrix.suite.dto.AutomationDtos;
import com.veltrix.suite.security.TenantSecurityService;
import com.veltrix.suite.service.AutomationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class AutomationController {

    private final AutomationService automationService;
    private final TenantSecurityService tenantSecurity;

    public AutomationController(AutomationService automationService, TenantSecurityService tenantSecurity) {
        this.automationService = automationService;
        this.tenantSecurity = tenantSecurity;
    }

    @GetMapping("/automations")
    public ResponseEntity<Map<String, Object>> listAutomations(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:read");
        return ResponseEntity.ok(automationService.listAll(organizationId));
    }

    @PostMapping("/automations")
    public ResponseEntity<?> createAutomation(
            @PathVariable String organizationId,
            @Valid @RequestBody AutomationDtos.CreateAutomationRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(automationService.create(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PatchMapping("/automations/{automationId}")
    public ResponseEntity<?> updateAutomation(
            @PathVariable String organizationId,
            @PathVariable String automationId,
            @Valid @RequestBody AutomationDtos.UpdateAutomationRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:write");
        return ResponseEntity.ok(automationService.update(
                organizationId, automationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @DeleteMapping("/automations/{automationId}")
    public ResponseEntity<?> deleteAutomation(
            @PathVariable String organizationId,
            @PathVariable String automationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:write");
        automationService.delete(organizationId, automationId, ctx.user().getId(), ctx.user().getEmail());
        return ResponseEntity.ok(Map.of("deleted", true, "id", automationId));
    }

    @PostMapping("/automations/{automationId}/test")
    public ResponseEntity<Map<String, Object>> testAutomation(
            @PathVariable String organizationId,
            @PathVariable String automationId,
            @RequestBody(required = false) Map<String, Object> payload) {
        tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:read");
        return ResponseEntity.ok(automationService.testDryRun(organizationId, automationId, payload));
    }

    @PostMapping("/automations/{automationId}/run")
    public ResponseEntity<Map<String, Object>> runAutomation(
            @PathVariable String organizationId,
            @PathVariable String automationId,
            @Valid @RequestBody(required = false) AutomationDtos.RunAutomationRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:write");
        return ResponseEntity.ok(automationService.execute(
                organizationId, automationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping("/approvals/{approvalId}/approve")
    public ResponseEntity<?> approve(
            @PathVariable String organizationId,
            @PathVariable String approvalId,
            @Valid @RequestBody(required = false) AutomationDtos.ApprovalDecisionRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:approve");
        return ResponseEntity.ok(automationService.decideApproval(
                organizationId, approvalId, "approved", ctx.user().getId(), ctx.user().getEmail(),
                request != null ? request.comment() : null));
    }

    @PostMapping("/approvals/{approvalId}/reject")
    public ResponseEntity<?> reject(
            @PathVariable String organizationId,
            @PathVariable String approvalId,
            @Valid @RequestBody(required = false) AutomationDtos.ApprovalDecisionRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:approve");
        return ResponseEntity.ok(automationService.decideApproval(
                organizationId, approvalId, "rejected", ctx.user().getId(), ctx.user().getEmail(),
                request != null ? request.comment() : null));
    }
}
