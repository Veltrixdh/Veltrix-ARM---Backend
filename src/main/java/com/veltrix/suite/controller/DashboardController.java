package com.veltrix.suite.controller;

import com.veltrix.suite.dto.DashboardAndReportDtos.*;
import com.veltrix.suite.service.DashboardService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/dashboard")
    public ResponseEntity<Map<String, Object>> getSummary(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "30d") String period) {
        return ResponseEntity.ok(dashboardService.getSummary(organizationId, period));
    }

    @PostMapping("/dashboard/actions")
    public ResponseEntity<OperationalActionResponse> createAction(
            @PathVariable String organizationId,
            @Valid @RequestBody OperationalActionCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(dashboardService.createAction(organizationId, request));
    }

    @PatchMapping("/dashboard/actions/{actionId}/resolve")
    public ResponseEntity<OperationalActionResponse> resolveAction(
            @PathVariable String organizationId,
            @PathVariable String actionId) {
        return ResponseEntity.ok(dashboardService.resolveAction(organizationId, actionId));
    }

    @PostMapping("/scenarios")
    public ResponseEntity<ScenarioResponse> simulateScenario(
            @PathVariable String organizationId,
            @Valid @RequestBody ScenarioRequest request) {
        return ResponseEntity.ok(dashboardService.simulateScenario(organizationId, request));
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> getHealthIndex(@PathVariable String organizationId) {
        return ResponseEntity.ok(dashboardService.getHealthIndex(organizationId));
    }

    @GetMapping("/impact")
    public ResponseEntity<Map<String, Object>> getImpactMap(
            @PathVariable String organizationId,
            @RequestParam String id,
            @RequestParam(required = false) String label) {
        return ResponseEntity.ok(Map.of(
                "organizationId", organizationId,
                "id", id,
                "label", label != null ? label : id,
                "summary", dashboardService.getHealthIndex(organizationId)
        ));
    }
}
