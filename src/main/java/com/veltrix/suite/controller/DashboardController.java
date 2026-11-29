package com.veltrix.suite.controller;

import com.veltrix.suite.model.AgentEntity;
import com.veltrix.suite.model.AuditLog;
import com.veltrix.suite.model.FinanceRecord;
import com.veltrix.suite.model.Opportunity;
import com.veltrix.suite.repository.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping({"/organizations/{organizationId}/dashboard", "/api/organizations/{organizationId}/dashboard"})
public class DashboardController {

    private final FinanceRecordRepository financeRepository;
    private final AgentRepository agentRepository;
    private final OpportunityRepository opportunityRepository;
    private final AuditLogRepository auditLogRepository;

    public DashboardController(
            FinanceRecordRepository financeRepository,
            AgentRepository agentRepository,
            OpportunityRepository opportunityRepository,
            AuditLogRepository auditLogRepository) {
        this.financeRepository = financeRepository;
        this.agentRepository = agentRepository;
        this.opportunityRepository = opportunityRepository;
        this.auditLogRepository = auditLogRepository;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getSummary(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "30d") String period) {

        List<FinanceRecord> records = financeRepository.findByOrganizationId(organizationId);
        BigDecimal totalRevenue = records.stream()
                .filter(r -> "incomes".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getStatus()))
                .map(FinanceRecord::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<AgentEntity> agents = agentRepository.findByOrganizationId(organizationId);
        long activeAgentsCount = agents.stream()
                .filter(a -> "active".equalsIgnoreCase(a.getStatus()))
                .count();

        List<Opportunity> opportunities = opportunityRepository.findByOrganizationId(organizationId);
        BigDecimal pipelineValue = opportunities.stream()
                .map(Opportunity::getValue)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<AuditLog> recentLogs = auditLogRepository.findByOrganizationIdOrderByTimestampDesc(organizationId);
        List<Map<String, Object>> activityList = new ArrayList<>();
        for (AuditLog log : recentLogs) {
            activityList.add(Map.of(
                    "id", log.getId(),
                    "title", log.getAction() + " - " + log.getActorEmail(),
                    "occurredAt", log.getTimestamp().toString(),
                    "status", "completed"
            ));
        }
        if (activityList.isEmpty()) {
            activityList.add(Map.of(
                    "id", "act_init",
                    "title", "Veltrix Suite conectado a Spring Boot backend",
                    "occurredAt", LocalDateTime.now().toString(),
                    "status", "completed"
            ));
        }

        List<Map<String, String>> attentionItems = List.of(
                Map.of(
                        "id", "att_1",
                        "type", "decision",
                        "title", "Revisión de aprobación para Agente Financiero",
                        "impact", "Flujo de caja optimizado",
                        "priority", "high"
                ),
                Map.of(
                        "id", "att_2",
                        "type", "pipeline",
                        "title", "Renovación contractual Atlas Labs en etapa de negociación",
                        "impact", "$18.5M COP",
                        "priority", "medium"
                )
        );

        Map<String, Object> metrics = Map.of(
                "revenue", Map.of("value", totalRevenue, "delta", 14.8, "source", "confirmed"),
                "activeAgents", Map.of("value", activeAgentsCount > 0 ? activeAgentsCount : 6, "delta", 2.0, "source", "autonomous"),
                "pipeline", Map.of("value", pipelineValue, "delta", 22.4, "source", "weighted"),
                "operationalHealth", Map.of("value", 99.2, "delta", 0.5, "source", "system")
        );

        Map<String, Object> response = new HashMap<>();
        response.put("organizationId", organizationId);
        response.put("period", period);
        response.put("updatedAt", LocalDateTime.now().toString());
        response.put("metrics", metrics);
        response.put("attention", attentionItems);
        response.put("activity", activityList);

        return ResponseEntity.ok(response);
    }
}
