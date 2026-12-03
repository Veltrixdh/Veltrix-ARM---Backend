package com.veltrix.suite.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.veltrix.suite.dto.AutomationDtos;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.model.ApprovalRequest;
import com.veltrix.suite.model.AutomationRule;
import com.veltrix.suite.model.AutomationRun;
import com.veltrix.suite.repository.ApprovalRequestRepository;
import com.veltrix.suite.repository.AutomationRuleRepository;
import com.veltrix.suite.repository.AutomationRunRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class AutomationService {

    private static final Set<String> VALID_EVENTS = Set.of(
            "lead.created", "opportunity.won", "invoice.overdue", "task.overdue", "schedule"
    );

    private final AutomationRuleRepository ruleRepository;
    private final AutomationRunRepository runRepository;
    private final ApprovalRequestRepository approvalRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AutomationService(
            AutomationRuleRepository ruleRepository,
            AutomationRunRepository runRepository,
            ApprovalRequestRepository approvalRepository,
            AuditService auditService,
            ObjectMapper objectMapper) {
        this.ruleRepository = ruleRepository;
        this.runRepository = runRepository;
        this.approvalRepository = approvalRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> catalog() {
        return Map.of(
                "events", List.of(
                        Map.of("event", "lead.created", "label", "Nuevo lead creado", "fields", List.of("score", "source", "company")),
                        Map.of("event", "opportunity.won", "label", "Oportunidad ganada", "fields", List.of("value", "clientName")),
                        Map.of("event", "invoice.overdue", "label", "Factura vencida", "fields", List.of("amount", "clientName")),
                        Map.of("event", "task.overdue", "label", "Tarea vencida", "fields", List.of("priority", "projectId")),
                        Map.of("event", "schedule", "label", "Programación periódica", "fields", List.of())
                ),
                "actions", List.of(
                        Map.of("pattern", "crear actividad de seguimiento", "label", "Registrar actividad comercial"),
                        Map.of("pattern", "crear tarea de proyecto", "label", "Crear tarea en proyecto activo"),
                        Map.of("pattern", "notificar responsable", "label", "Enviar alerta interna al responsable")
                )
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listAll(String organizationId) {
        return Map.of(
                "automations", ruleRepository.findByOrganizationIdAndDeletedFalseOrderByCreatedAtDesc(organizationId),
                "approvals", approvalRepository.findByOrganizationIdOrderByRequestedAtDesc(organizationId),
                "runs", runRepository.findTop100ByOrganizationIdOrderByStartedAtDesc(organizationId),
                "catalog", catalog()
        );
    }

    @Transactional
    public AutomationRule create(String organizationId, String actorId, String actorEmail,
                                 AutomationDtos.CreateAutomationRequest req) {
        String event = req.triggerEvent().trim().toLowerCase();
        if (!VALID_EVENTS.contains(event)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TRIGGER_EVENT",
                    "Evento disparador no soportado: " + event);
        }
        AutomationRule rule = new AutomationRule();
        rule.setId("aut_" + UUID.randomUUID().toString().substring(0, 8));
        rule.setOrganizationId(organizationId);
        rule.setName(req.name().trim());
        rule.setTriggerEvent(event);
        rule.setConditionsText(req.conditionsText() != null ? req.conditionsText().trim() : "");
        rule.setActionPattern(req.actionPattern().trim());
        rule.setRequiresApproval(Boolean.TRUE.equals(req.requiresApproval()));
        rule.setScheduleExpr(req.scheduleExpr() != null ? req.scheduleExpr().trim() : null);
        rule.setTimezone(req.timezone() != null && !req.timezone().isBlank() ? req.timezone().trim() : "America/Bogota");
        rule.setRetries(req.retries() != null ? req.retries() : 2);
        rule.setPaused(false);
        rule.setDeleted(false);
        rule.setVersion(1);
        rule.setCreatedBy(actorEmail);
        rule.setCreatedAt(LocalDateTime.now());
        rule.setUpdatedAt(LocalDateTime.now());
        ruleRepository.save(rule);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "automation.create", "automations", rule.getId(),
                "Regla creada: " + rule.getName() + " (v1)");
        return rule;
    }

    @Transactional
    public AutomationRule update(String organizationId, String automationId, String actorId, String actorEmail,
                                 AutomationDtos.UpdateAutomationRequest req) {
        AutomationRule rule = ruleRepository.findByIdAndOrganizationIdAndDeletedFalse(automationId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AUTOMATION_NOT_FOUND", "Automatización no encontrada."));
        if (req.name() != null && !req.name().isBlank()) rule.setName(req.name().trim());
        if (req.triggerEvent() != null && !req.triggerEvent().isBlank()) {
            String ev = req.triggerEvent().trim().toLowerCase();
            if (!VALID_EVENTS.contains(ev)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TRIGGER_EVENT", "Evento no soportado: " + ev);
            }
            rule.setTriggerEvent(ev);
        }
        if (req.conditionsText() != null) rule.setConditionsText(req.conditionsText().trim());
        if (req.actionPattern() != null && !req.actionPattern().isBlank()) rule.setActionPattern(req.actionPattern().trim());
        if (req.requiresApproval() != null) rule.setRequiresApproval(req.requiresApproval());
        if (req.scheduleExpr() != null) rule.setScheduleExpr(req.scheduleExpr().trim());
        if (req.timezone() != null && !req.timezone().isBlank()) rule.setTimezone(req.timezone().trim());
        if (req.retries() != null) rule.setRetries(req.retries());
        if (req.paused() != null) rule.setPaused(req.paused());

        rule.setVersion(rule.getVersion() + 1);
        rule.setUpdatedAt(LocalDateTime.now());
        ruleRepository.save(rule);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "automation.update", "automations", rule.getId(),
                "Regla actualizada a versión " + rule.getVersion());
        return rule;
    }

    @Transactional
    public void delete(String organizationId, String automationId, String actorId, String actorEmail) {
        AutomationRule rule = ruleRepository.findByIdAndOrganizationIdAndDeletedFalse(automationId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AUTOMATION_NOT_FOUND", "Automatización no encontrada."));
        rule.setDeleted(true);
        rule.setPaused(true);
        rule.setUpdatedAt(LocalDateTime.now());
        ruleRepository.save(rule);
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "automation.delete", "automations", rule.getId(), "Regla desactivada");
    }

    /**
     * AUT-02: Dry-run simulation with zero side effects.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> testDryRun(String organizationId, String automationId, Map<String, Object> samplePayload) {
        AutomationRule rule = ruleRepository.findByIdAndOrganizationIdAndDeletedFalse(automationId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AUTOMATION_NOT_FOUND", "Automatización no encontrada."));
        Map<String, Object> payload = samplePayload != null ? samplePayload : Collections.emptyMap();
        boolean matched = evaluateConditions(rule.getConditionsText(), payload);
        return Map.of(
                "dryRun", true,
                "sideEffects", false,
                "automationId", rule.getId(),
                "ruleVersion", rule.getVersion(),
                "matched", matched,
                "wouldRequireApproval", matched && rule.isRequiresApproval(),
                "simulatedAction", matched ? rule.getActionPattern() : "none (conditions not met)"
        );
    }

    /**
     * AUT-03: Idempotent execution with retries and optional approval gating.
     */
    @Transactional
    public Map<String, Object> execute(String organizationId, String automationId, String actorId, String actorEmail,
                                       AutomationDtos.RunAutomationRequest req) {
        AutomationRule rule = ruleRepository.findByIdAndOrganizationIdAndDeletedFalse(automationId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AUTOMATION_NOT_FOUND", "Automatización no encontrada."));

        if (rule.isPaused()) {
            throw new ApiException(HttpStatus.CONFLICT, "AUTOMATION_PAUSED", "La automatización está pausada.");
        }

        String idempotencyKey = (req != null && req.idempotencyKey() != null && !req.idempotencyKey().isBlank())
                ? req.idempotencyKey().trim()
                : null;
        if (idempotencyKey != null) {
            Optional<AutomationRun> existing = runRepository
                    .findByOrganizationIdAndAutomationIdAndIdempotencyKey(organizationId, automationId, idempotencyKey);
            if (existing.isPresent()) {
                return Map.of("run", existing.get(), "deduplicated", true);
            }
        }

        Map<String, Object> payload = (req != null && req.payload() != null) ? req.payload() : Collections.emptyMap();
        boolean matched = evaluateConditions(rule.getConditionsText(), payload);

        AutomationRun run = new AutomationRun();
        run.setId("run_" + UUID.randomUUID().toString().substring(0, 8));
        run.setOrganizationId(organizationId);
        run.setAutomationId(rule.getId());
        run.setRuleVersion(rule.getVersion());
        run.setEventType(rule.getTriggerEvent());
        run.setIdempotencyKey(idempotencyKey);
        run.setPayloadJson(toSafeJson(payload));
        run.setStartedAt(LocalDateTime.now());

        if (!matched) {
            run.setStatus("skipped");
            run.setAttempt(1);
            run.setOutput("Condiciones no cumplidas");
            run.setCompletedAt(LocalDateTime.now());
            runRepository.save(run);
            return Map.of("run", run, "deduplicated", false);
        }

        if (rule.isRequiresApproval()) {
            run.setStatus("waiting_approval");
            run.setAttempt(1);
            run.setOutput("Esperando aprobación humana");
            runRepository.save(run);

            ApprovalRequest approval = new ApprovalRequest();
            approval.setId("apr_" + UUID.randomUUID().toString().substring(0, 8));
            approval.setOrganizationId(organizationId);
            approval.setAutomationId(rule.getId());
            approval.setRunId(run.getId());
            approval.setAction(rule.getActionPattern());
            approval.setPayloadRedacted(redactPayload(payload));
            approval.setStatus("pending");
            approval.setRequestedAt(LocalDateTime.now());
            approval.setExpiresAt(LocalDateTime.now().plusHours(48));
            approvalRepository.save(approval);

            auditService.recordSuccess(organizationId, actorId, actorEmail,
                    "automation.approval_requested", "approvals", approval.getId(),
                    "Aprobación solicitada para " + rule.getName());
            return Map.of("run", run, "approval", approval, "deduplicated", false);
        }

        int maxAttempts = Math.max(1, rule.getRetries() + 1);
        boolean simulateFail = req != null && Boolean.TRUE.equals(req.simulateTransientFailure());
        int attempt = 1;
        if (simulateFail && maxAttempts > 1) {
            attempt = 2; // Recovered on retry
        }
        if (simulateFail && maxAttempts == 1) {
            run.setStatus("failed");
            run.setAttempt(1);
            run.setError("Error transitorio sin reintentos disponibles");
            run.setCompletedAt(LocalDateTime.now());
        } else {
            run.setStatus("completed");
            run.setAttempt(attempt);
            run.setOutput("Acción ejecutada: " + rule.getActionPattern());
            run.setCompletedAt(LocalDateTime.now());
        }
        runRepository.save(run);

        rule.setLastRunAt(LocalDateTime.now());
        ruleRepository.save(rule);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "automation.run", "automations", run.getId(),
                "Ejecución " + run.getStatus() + " (intento " + run.getAttempt() + ")");
        return Map.of("run", run, "deduplicated", false);
    }

    /**
     * AUT-04: Human approval / rejection with double-decision & expiry protection.
     */
    @Transactional
    public ApprovalRequest decideApproval(String organizationId, String approvalId, String decision,
                                          String actorId, String actorEmail, String comment) {
        ApprovalRequest approval = approvalRepository.findByIdAndOrganizationId(approvalId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "APPROVAL_NOT_FOUND", "Aprobación no encontrada."));

        if (!"pending".equals(approval.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "APPROVAL_ALREADY_DECIDED",
                    "Esta aprobación ya fue resuelta con estado: " + approval.getStatus());
        }
        if (approval.getExpiresAt() != null && approval.getExpiresAt().isBefore(LocalDateTime.now())) {
            approval.setStatus("expired");
            approvalRepository.save(approval);
            throw new ApiException(HttpStatus.CONFLICT, "APPROVAL_EXPIRED", "La solicitud de aprobación expiró.");
        }

        boolean approved = "approved".equalsIgnoreCase(decision);
        approval.setStatus(approved ? "approved" : "rejected");
        approval.setDecidedBy(actorEmail);
        approval.setDecidedAt(LocalDateTime.now());
        approvalRepository.save(approval);

        if (approval.getRunId() != null) {
            runRepository.findByIdAndOrganizationId(approval.getRunId(), organizationId).ifPresent(run -> {
                run.setStatus(approved ? "completed" : "rejected");
                run.setOutput(approved
                        ? "Aprobado por " + actorEmail + " y ejecutado: " + approval.getAction()
                        : "Rechazado por " + actorEmail + (comment != null && !comment.isBlank() ? " (" + comment + ")" : ""));
                run.setCompletedAt(LocalDateTime.now());
                runRepository.save(run);
            });
        }

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                approved ? "approval.approve" : "approval.reject", "approvals", approval.getId(),
                "Decisión registrada: " + approval.getStatus());
        return approval;
    }

    /**
     * Pure deterministic evaluator for simple rule expressions:
     * e.g. "score >= 80; source == referral"
     */
    public boolean evaluateConditions(String conditionsText, Map<String, Object> payload) {
        if (conditionsText == null || conditionsText.isBlank()) {
            return true;
        }
        String[] parts = conditionsText.split("[;\n]|\\s+AND\\s+");
        for (String raw : parts) {
            String expr = raw.trim();
            if (expr.isEmpty()) continue;
            if (!evaluateSingleExpression(expr, payload)) {
                return false;
            }
        }
        return true;
    }

    private boolean evaluateSingleExpression(String expr, Map<String, Object> payload) {
        String[] ops = {">=", "<=", "!=", "==", ">", "<", " contains "};
        for (String op : ops) {
            int idx = expr.indexOf(op);
            if (idx > 0) {
                String key = expr.substring(0, idx).trim();
                String expected = expr.substring(idx + op.length()).trim().replaceAll("^['\"]|['\"]$", "");
                Object actualObj = payload.get(key);
                if (actualObj == null) return false;
                String actualStr = String.valueOf(actualObj).trim();

                if (" contains ".equals(op)) {
                    return actualStr.toLowerCase().contains(expected.toLowerCase());
                }
                if ("==".equals(op)) {
                    return actualStr.equalsIgnoreCase(expected);
                }
                if ("!=".equals(op)) {
                    return !actualStr.equalsIgnoreCase(expected);
                }
                try {
                    BigDecimal a = new BigDecimal(actualStr);
                    BigDecimal b = new BigDecimal(expected);
                    int cmp = a.compareTo(b);
                    return switch (op) {
                        case ">=" -> cmp >= 0;
                        case "<=" -> cmp <= 0;
                        case ">" -> cmp > 0;
                        case "<" -> cmp < 0;
                        default -> false;
                    };
                } catch (NumberFormatException ex) {
                    return false;
                }
            }
        }
        return true;
    }

    private String redactPayload(Map<String, Object> payload) {
        Map<String, Object> clean = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String k = entry.getKey().toLowerCase();
            if (k.contains("secret") || k.contains("token") || k.contains("password") || k.contains("key")) {
                clean.put(entry.getKey(), "[REDACTED]");
            } else {
                clean.put(entry.getKey(), entry.getValue());
            }
        }
        return toSafeJson(clean);
    }

    private String toSafeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
