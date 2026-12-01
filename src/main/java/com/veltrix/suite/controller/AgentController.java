package com.veltrix.suite.controller;

import com.veltrix.suite.model.AgentEntity;
import com.veltrix.suite.repository.AgentRepository;
import com.veltrix.suite.security.TenantSecurityService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Tenant-isolated stub for Agent endpoints (AI/Agent stories deferred per scope).
 */
@RestController
@RequestMapping({"/organizations/{organizationId}/agents", "/api/organizations/{organizationId}/agents"})
public class AgentController {

    private final AgentRepository agentRepository;
    private final TenantSecurityService tenantSecurity;

    public AgentController(AgentRepository agentRepository, TenantSecurityService tenantSecurity) {
        this.agentRepository = agentRepository;
        this.tenantSecurity = tenantSecurity;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listAgents(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "agents", "agents:read");
        List<AgentEntity> entities = agentRepository.findByOrganizationId(organizationId);
        return ResponseEntity.ok(Map.of("agents", entities));
    }

    @RequestMapping(value = "/{agentId}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public ResponseEntity<?> updateAgent(
            @PathVariable String organizationId,
            @PathVariable String agentId,
            @RequestBody Map<String, Object> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "agents", "agents:write");
        return agentRepository.findById(agentId).map(a -> {
            tenantSecurity.verifyResourceTenant(organizationId, a.getOrganizationId(), ctx, "agents", agentId);
            if (body.get("autonomy") != null) a.setAutonomy(body.get("autonomy").toString());
            if (body.get("status") != null) a.setStatus(body.get("status").toString());
            agentRepository.save(a);
            return ResponseEntity.ok(a);
        }).orElse(ResponseEntity.notFound().build());
    }
}
