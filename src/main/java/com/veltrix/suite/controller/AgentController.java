package com.veltrix.suite.controller;

import com.veltrix.suite.model.AgentEntity;
import com.veltrix.suite.repository.AgentRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping({"/organizations/{organizationId}/agents", "/api/organizations/{organizationId}/agents"})
public class AgentController {

    private final AgentRepository agentRepository;

    public AgentController(AgentRepository agentRepository) {
        this.agentRepository = agentRepository;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listAgents(@PathVariable String organizationId) {
        List<AgentEntity> entities = agentRepository.findByOrganizationId(organizationId);
        List<Map<String, Object>> agents = new ArrayList<>();

        for (AgentEntity a : entities) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", a.getId());
            map.put("name", a.getName());
            map.put("area", a.getArea());
            map.put("objective", a.getObjective() != null ? a.getObjective() : "Optimización continua del área");
            map.put("autonomy", a.getAutonomy());
            map.put("status", a.getStatus());
            map.put("successRate", a.getSuccessRate());
            map.put("executions", a.getExecutions());
            map.put("errorCount", a.getErrorCount());
            map.put("tools", List.of("CRM Conector", "ERP Sync", "Document Scanner"));
            map.put("sources", List.of("Base de Conocimiento", "PostgreSQL", "APIs"));
            agents.add(map);
        }

        return ResponseEntity.ok(Map.of("agents", agents));
    }

    @PostMapping("/{agentKey}/run")
    public ResponseEntity<?> runAgent(
            @PathVariable String organizationId,
            @PathVariable String agentKey,
            @RequestBody(required = false) Map<String, Object> body) {

        String runId = "run_" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> run = Map.of(
                "id", runId,
                "agentId", agentKey,
                "status", "completed",
                "startedAt", LocalDateTime.now().minusSeconds(3).toString(),
                "completedAt", LocalDateTime.now().toString(),
                "result", "Ejecución simulada con éxito. Agente operó con 99.8% de precisión sobre los registros.",
                "reviewRequired", false
        );

        agentRepository.findById(agentKey).ifPresent(a -> {
            a.setExecutions(a.getExecutions() + 1);
            agentRepository.save(a);
        });

        return ResponseEntity.ok(Map.of("run", run));
    }

    @PutMapping("/{agentId}")
    public ResponseEntity<?> updateAgent(
            @PathVariable String agentId,
            @RequestBody Map<String, Object> body) {

        return agentRepository.findById(agentId).map(a -> {
            if (body.get("autonomy") != null) {
                a.setAutonomy((String) body.get("autonomy"));
            }
            if (body.get("status") != null) {
                a.setStatus((String) body.get("status"));
            }
            agentRepository.save(a);
            return ResponseEntity.ok(a);
        }).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/runs")
    public ResponseEntity<?> listRuns(@PathVariable String organizationId) {
        List<Map<String, Object>> runs = List.of(
                Map.of(
                        "id", "run_101",
                        "agentId", "agt_1",
                        "agentName", "Director Operativo",
                        "status", "completed",
                        "startedAt", LocalDateTime.now().minusMinutes(45).toString(),
                        "completedAt", LocalDateTime.now().minusMinutes(44).toString(),
                        "result", "Balance de carga de agentes y verificación de tareas críticas completado sin anomalías."
                ),
                Map.of(
                        "id", "run_102",
                        "agentId", "agt_3",
                        "agentName", "Agente Financiero",
                        "status", "completed",
                        "startedAt", LocalDateTime.now().minusHours(2).toString(),
                        "completedAt", LocalDateTime.now().minusHours(2).toString(),
                        "result", "Conciliación automática de facturas frente a ingresos de banco."
                )
        );

        return ResponseEntity.ok(Map.of("runs", runs));
    }

    @PostMapping("/runs/{runId}/review")
    public ResponseEntity<?> reviewRun(
            @PathVariable String runId,
            @RequestBody Map<String, Object> body) {

        String decision = (String) body.getOrDefault("decision", "approved");
        return ResponseEntity.ok(Map.of(
                "id", runId,
                "status", "approved".equalsIgnoreCase(decision) ? "approved" : "rejected",
                "reviewedAt", LocalDateTime.now().toString(),
                "decision", decision
        ));
    }
}
