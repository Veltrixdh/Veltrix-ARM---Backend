package com.veltrix.suite.service;

import com.veltrix.suite.dto.DashboardAndReportDtos.*;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.security.PermissionMatrix;
import com.veltrix.suite.security.TenantSecurityService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@Service
public class DashboardService {

    private static final ZoneId BOGOTA_ZONE = ZoneId.of("America/Bogota");

    private final FinanceRecordRepository financeRepository;
    private final OpportunityRepository opportunityRepository;
    private final ProjectRepository projectRepository;
    private final ProjectTaskRepository taskRepository;
    private final AuditLogRepository auditLogRepository;
    private final OperationalActionRepository actionRepository;
    private final MembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    public DashboardService(
            FinanceRecordRepository financeRepository,
            OpportunityRepository opportunityRepository,
            ProjectRepository projectRepository,
            ProjectTaskRepository taskRepository,
            AuditLogRepository auditLogRepository,
            OperationalActionRepository actionRepository,
            MembershipRepository membershipRepository,
            UserRepository userRepository,
            TenantSecurityService tenantSecurity,
            AuditService auditService) {
        this.financeRepository = financeRepository;
        this.opportunityRepository = opportunityRepository;
        this.projectRepository = projectRepository;
        this.taskRepository = taskRepository;
        this.auditLogRepository = auditLogRepository;
        this.actionRepository = actionRepository;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSummary(String organizationId, String period) {
        tenantSecurity.requireOrgAccess(organizationId, null, "dashboard:read");
        String safePeriod = normalizePeriod(period);
        LocalDate fromDate = periodStartDate(safePeriod);
        LocalDate today = LocalDate.now(BOGOTA_ZONE);

        List<FinanceRecord> allFinance = financeRepository.findByOrganizationId(organizationId);
        List<FinanceRecord> periodFinance = allFinance.stream()
                .filter(r -> !r.getDate().isBefore(fromDate))
                .toList();

        BigDecimal confirmedIncome = periodFinance.stream()
                .filter(r -> "incomes".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getSource()))
                .map(FinanceRecord::getAmount)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);

        BigDecimal confirmedExpenses = periodFinance.stream()
                .filter(r -> "expenses".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getSource()))
                .map(FinanceRecord::getAmount)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);

        BigDecimal netCashFlow = confirmedIncome.subtract(confirmedExpenses);

        List<Opportunity> opportunities = opportunityRepository.findByOrganizationId(organizationId);
        BigDecimal weightedPipeline = CrmService.calculateWeightedPipeline(opportunities);

        List<Project> projects = projectRepository.findByOrganizationId(organizationId);
        List<ProjectTask> tasks = taskRepository.findByOrganizationId(organizationId);
        long overdueTasks = tasks.stream().filter(ProjectTask::isOverdue).count();
        long overdueInvoices = allFinance.stream()
                .filter(r -> "invoices".equalsIgnoreCase(r.getType())
                        && !"paid".equalsIgnoreCase(r.getStatus())
                        && !"cancelled".equalsIgnoreCase(r.getStatus())
                        && r.getDate().isBefore(today))
                .count();

        double healthScore = Math.max(0.0, 100.0 - (overdueTasks * 5.0) - (overdueInvoices * 10.0));

        // Real pending attention items (CMD-02-CA01)
        List<Map<String, Object>> attention = new ArrayList<>();
        for (FinanceRecord inv : allFinance) {
            if ("invoices".equalsIgnoreCase(inv.getType())
                    && !"paid".equalsIgnoreCase(inv.getStatus())
                    && !"cancelled".equalsIgnoreCase(inv.getStatus())
                    && inv.getDate().isBefore(today)) {
                attention.add(Map.of(
                        "id", inv.getId(),
                        "type", "risk",
                        "title", "Factura vencida: " + (inv.getInvoiceNumber() != null ? inv.getInvoiceNumber() : inv.getId()),
                        "impact", inv.getAmount() + " COP",
                        "priority", "high"
                ));
            }
        }
        for (ProjectTask t : tasks) {
            if (t.isOverdue()) {
                attention.add(Map.of(
                        "id", t.getId(),
                        "type", "risk",
                        "title", "Tarea vencida: " + t.getTitle(),
                        "impact", "Entrega " + t.getDueDate(),
                        "priority", t.getPriority()
                ));
            }
        }
        for (OperationalAction act : actionRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId)) {
            if ("open".equalsIgnoreCase(act.getStatus())) {
                attention.add(Map.of(
                        "id", act.getId(),
                        "type", "follow-up",
                        "title", act.getTitle(),
                        "impact", act.getAssigneeName() != null ? "Responsable: " + act.getAssigneeName() : "Sin responsable",
                        "priority", act.getPriority()
                ));
            }
        }

        List<Map<String, Object>> activityList = auditLogRepository.findByOrganizationIdOrderByTimestampDesc(organizationId)
                .stream().limit(20)
                .map(log -> Map.<String, Object>of(
                        "id", log.getId(),
                        "title", log.getAction() + " · " + log.getActorEmail(),
                        "occurredAt", log.getTimestamp().toString(),
                        "status", log.getOutcome()
                )).toList();

        Map<String, Object> metrics = Map.of(
                "revenue", Map.of("value", confirmedIncome, "delta", 0.0, "source", "confirmed", "currency", "COP", "period", safePeriod),
                "cashFlow", Map.of("value", netCashFlow, "delta", 0.0, "source", "confirmed", "currency", "COP", "period", safePeriod),
                "activeAgents", Map.of("value", projects.stream().filter(p -> "active".equalsIgnoreCase(p.getStatus())).count(), "delta", 0.0, "source", "real"),
                "pipeline", Map.of("value", weightedPipeline, "delta", 0.0, "source", "weighted", "currency", "COP"),
                "operationalHealth", Map.of("value", healthScore, "delta", 0.0, "source", "real")
        );

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("organizationId", organizationId);
        response.put("period", safePeriod);
        response.put("fromDate", fromDate.toString());
        response.put("currency", "COP");
        response.put("updatedAt", LocalDateTime.now().toString());
        response.put("metrics", metrics);
        response.put("attention", attention);
        response.put("activity", activityList);
        return response;
    }

    /**
     * Creates a persistent OperationalAction assigned to a person (CMD-02, without AI agents).
     */
    @Transactional
    public OperationalActionResponse createAction(String organizationId, OperationalActionCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "dashboard:read");
        if (!PermissionMatrix.hasPermission(ctx.role(), "projects:write") && !PermissionMatrix.hasPermission(ctx.role(), "crm:write")) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tu rol no tiene permiso para crear acciones operativas.");
        }

        if (req.idempotencyKey() != null && !req.idempotencyKey().isBlank()) {
            Optional<OperationalAction> dup = actionRepository.findByOrganizationIdAndIdempotencyKey(organizationId, req.idempotencyKey().trim());
            if (dup.isPresent()) {
                throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_ACTION", "Ya existe una acción operativa registrada con esa clave.");
            }
        }

        String assigneeId = req.assigneeUserId();
        String assigneeName = ctx.user().getNombre();
        if (assigneeId != null && !assigneeId.isBlank()) {
            membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(assigneeId, organizationId)
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ASSIGNEE", "El responsable no pertenece a esta organización."));
            assigneeName = userRepository.findById(assigneeId).map(User::getNombre).orElse("Miembro");
        } else {
            assigneeId = ctx.user().getId();
        }

        String id = "actop_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        OperationalAction action = new OperationalAction(
                id, organizationId, req.title().trim(), req.description(),
                assigneeId, assigneeName, req.priority() != null ? req.priority() : "medium",
                req.idempotencyKey() != null ? req.idempotencyKey().trim() : null,
                ctx.user().getEmail()
        );
        actionRepository.save(action);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "dashboard.action.create", "dashboard", id, "Acción asignada a " + assigneeName);
        return toActionResponse(action);
    }

    @Transactional
    public OperationalActionResponse resolveAction(String organizationId, String actionId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "dashboard:read");
        if (!PermissionMatrix.hasPermission(ctx.role(), "projects:write") && !PermissionMatrix.hasPermission(ctx.role(), "crm:write")) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "No tienes permiso para resolver acciones.");
        }
        OperationalAction action = actionRepository.findById(actionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACTION_NOT_FOUND", "Acción operativa no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, action.getOrganizationId(), ctx, "dashboard", actionId);

        action.setStatus("resolved");
        action.setResolvedAt(LocalDateTime.now());
        actionRepository.save(action);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "dashboard.action.resolve", "dashboard", actionId, "Acción resuelta");
        return toActionResponse(action);
    }

    /**
     * Pure scenario simulator (CMD-03). Never mutates finance records!
     * Formula: closures = round(opportunities * rate / 100), revenue = closures * averageDeal, result = revenue - totalCosts.
     */
    @Transactional(readOnly = true)
    public ScenarioResponse simulateScenario(String organizationId, ScenarioRequest req) {
        tenantSecurity.requireOrgAccess(organizationId, null, "dashboard:read");

        int oppsCount = req.opportunities() != null
                ? req.opportunities()
                : (int) opportunityRepository.findByOrganizationId(organizationId).stream()
                .filter(o -> !o.isArchived() && !"won".equalsIgnoreCase(o.getStage()) && !"lost".equalsIgnoreCase(o.getStage()))
                .count();

        return calculateScenario(oppsCount, req.conversionRate(), req.averageDeal(), req.monthlyExpenses(),
                req.extraHiringCost() != null ? req.extraHiringCost() : BigDecimal.ZERO);
    }

    public static ScenarioResponse calculateScenario(
            int opportunities,
            BigDecimal conversionRate,
            BigDecimal averageDeal,
            BigDecimal monthlyExpenses,
            BigDecimal extraHiringCost) {
        if (opportunities < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OPPORTUNITIES", "El número de oportunidades no puede ser negativo.");
        }
        if (conversionRate.compareTo(BigDecimal.ZERO) < 0 || conversionRate.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RATE", "La tasa de conversión debe estar entre 0 y 100.");
        }
        long closures = BigDecimal.valueOf(opportunities)
                .multiply(conversionRate)
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
                .longValue();

        BigDecimal projectedRevenue = averageDeal.multiply(BigDecimal.valueOf(closures)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalCosts = monthlyExpenses.add(extraHiringCost).setScale(2, RoundingMode.HALF_UP);
        BigDecimal projectedResult = projectedRevenue.subtract(totalCosts).setScale(2, RoundingMode.HALF_UP);

        String assumptions = "Simulación hipotética (no modifica datos reales): " + opportunities + " oportunidades × "
                + conversionRate + "% = " + closures + " cierres × " + averageDeal + " COP − " + totalCosts + " COP costos.";

        return new ScenarioResponse(true, "COP", opportunities, conversionRate, averageDeal, totalCosts,
                closures, projectedRevenue, projectedResult, assumptions);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getHealthIndex(String organizationId) {
        Map<String, Object> summary = getSummary(organizationId, "30d");
        @SuppressWarnings("unchecked")
        Map<String, Object> metrics = (Map<String, Object>) summary.get("metrics");
        return Map.of(
                "organizationId", organizationId,
                "health", metrics.get("operationalHealth"),
                "pendingAttentionCount", ((List<?>) summary.get("attention")).size(),
                "calculatedAt", LocalDateTime.now().toString()
        );
    }

    private String normalizePeriod(String p) {
        if (p == null) return "30d";
        return switch (p.trim().toLowerCase()) {
            case "7d", "30d", "90d", "ytd" -> p.trim().toLowerCase();
            default -> "30d";
        };
    }

    private LocalDate periodStartDate(String period) {
        LocalDate today = LocalDate.now(BOGOTA_ZONE);
        return switch (period) {
            case "7d" -> today.minusDays(7);
            case "90d" -> today.minusDays(90);
            case "ytd" -> LocalDate.of(today.getYear(), 1, 1);
            default -> today.minusDays(30);
        };
    }

    private OperationalActionResponse toActionResponse(OperationalAction a) {
        return new OperationalActionResponse(
                a.getId(), a.getTitle(), a.getDescription(), a.getAssigneeUserId(), a.getAssigneeName(),
                a.getPriority(), a.getStatus(), a.getCreatedBy(), a.getCreatedAt().toString(),
                a.getResolvedAt() != null ? a.getResolvedAt().toString() : null
        );
    }
}
