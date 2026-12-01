package com.veltrix.suite.service;

import com.veltrix.suite.dto.DashboardAndReportDtos.ReportDetailResponse;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.ApiException;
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

/**
 * Reconciled operational & financial reporting + CSV-injection-safe export (REP-01, REP-02).
 */
@Service
public class ReportService {

    private static final ZoneId BOGOTA_ZONE = ZoneId.of("America/Bogota");

    private final LeadRepository leadRepository;
    private final OpportunityRepository opportunityRepository;
    private final FinanceRecordRepository financeRepository;
    private final ProjectRepository projectRepository;
    private final ProjectTaskRepository taskRepository;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    public ReportService(
            LeadRepository leadRepository,
            OpportunityRepository opportunityRepository,
            FinanceRecordRepository financeRepository,
            ProjectRepository projectRepository,
            ProjectTaskRepository taskRepository,
            TenantSecurityService tenantSecurity,
            AuditService auditService) {
        this.leadRepository = leadRepository;
        this.opportunityRepository = opportunityRepository;
        this.financeRepository = financeRepository;
        this.projectRepository = projectRepository;
        this.taskRepository = taskRepository;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listAvailableReports(String organizationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "reports", "reports:read");
        List<String> available = new ArrayList<>();
        if (ctx.organization().hasModule("crm")) {
            available.add("conversion");
            available.add("pipeline");
            available.add("ventas");
        }
        if (ctx.organization().hasModule("finance")) {
            available.add("caja");
            available.add("rentabilidad");
        }
        if (ctx.organization().hasModule("projects")) {
            available.add("productividad");
        }
        return Map.of("reports", available, "updatedAt", LocalDateTime.now().toString());
    }

    @Transactional(readOnly = true)
    public ReportDetailResponse getReport(String organizationId, String key, String period) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "reports", "reports:read");
        String safePeriod = period != null && List.of("7d", "30d", "90d", "ytd").contains(period.toLowerCase()) ? period.toLowerCase() : "30d";
        LocalDate fromDate = switch (safePeriod) {
            case "7d" -> LocalDate.now(BOGOTA_ZONE).minusDays(7);
            case "90d" -> LocalDate.now(BOGOTA_ZONE).minusDays(90);
            case "ytd" -> LocalDate.of(LocalDate.now(BOGOTA_ZONE).getYear(), 1, 1);
            default -> LocalDate.now(BOGOTA_ZONE).minusDays(30);
        };

        return switch (key.toLowerCase()) {
            case "conversion" -> {
                requireModule(ctx, "crm");
                yield buildConversionReport(organizationId, safePeriod);
            }
            case "pipeline" -> {
                requireModule(ctx, "crm");
                yield buildPipelineReport(organizationId, safePeriod);
            }
            case "ventas" -> {
                requireModule(ctx, "crm");
                yield buildSalesReport(organizationId, safePeriod);
            }
            case "caja" -> {
                requireModule(ctx, "finance");
                yield buildCashFlowReport(organizationId, safePeriod, fromDate);
            }
            case "rentabilidad" -> {
                requireModule(ctx, "finance");
                yield buildProfitabilityReport(organizationId, safePeriod, fromDate);
            }
            case "productividad" -> {
                requireModule(ctx, "projects");
                yield buildProductivityReport(organizationId, safePeriod);
            }
            default -> throw new ApiException(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "Reporte no reconocido: " + key);
        };
    }

    @Transactional(readOnly = true)
    public String exportReportCsv(String organizationId, String key, String period) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "reports", "reports:export");
        ReportDetailResponse report = getReport(organizationId, key, period);

        StringBuilder sb = new StringBuilder();
        if (report.rows().isEmpty()) {
            sb.append("metric,value\n");
            for (Map.Entry<String, Object> e : report.metrics().entrySet()) {
                sb.append(CsvSanitizer.cell(e.getKey())).append(',').append(CsvSanitizer.cell(e.getValue())).append('\n');
            }
        } else {
            List<String> headers = new ArrayList<>(report.rows().get(0).keySet());
            sb.append(String.join(",", headers.stream().map(CsvSanitizer::cell).toList())).append('\n');
            for (Map<String, Object> row : report.rows()) {
                sb.append(String.join(",", headers.stream().map(h -> CsvSanitizer.cell(row.get(h))).toList())).append('\n');
            }
        }

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "report.export", "reports", key, "Exportación CSV de reporte " + key + " periodo=" + report.period());
        return sb.toString();
    }

    private ReportDetailResponse buildConversionReport(String orgId, String period) {
        List<Lead> leads = leadRepository.findByOrganizationId(orgId);
        List<Opportunity> opps = opportunityRepository.findByOrganizationId(orgId).stream().filter(o -> !o.isArchived()).toList();
        long totalLeads = leads.size();
        long convertedLeads = leads.stream().filter(l -> l.getConvertedOpportunityId() != null || "won".equalsIgnoreCase(l.getStage())).count();
        long wonOpps = opps.stream().filter(o -> "won".equalsIgnoreCase(o.getStage())).count();

        Object leadToOppRate = totalLeads > 0
                ? BigDecimal.valueOf(convertedLeads * 100.0 / totalLeads).setScale(2, RoundingMode.HALF_UP)
                : null;
        Object oppWinRate = !opps.isEmpty()
                ? BigDecimal.valueOf(wonOpps * 100.0 / opps.size()).setScale(2, RoundingMode.HALF_UP)
                : null;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalLeads", totalLeads);
        metrics.put("convertedLeads", convertedLeads);
        metrics.put("leadConversionRate", leadToOppRate);
        metrics.put("leadConversionLabel", leadToOppRate != null ? leadToOppRate + "%" : "No aplicable");
        metrics.put("totalOpportunities", opps.size());
        metrics.put("wonOpportunities", wonOpps);
        metrics.put("winRate", oppWinRate);
        metrics.put("winRateLabel", oppWinRate != null ? oppWinRate + "%" : "No aplicable");

        List<Map<String, Object>> rows = leads.stream().map(l -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", l.getId());
            r.put("name", l.getName());
            r.put("company", l.getCompany());
            r.put("stage", l.getStage());
            r.put("convertedOpportunityId", l.getConvertedOpportunityId() != null ? l.getConvertedOpportunityId() : "");
            return r;
        }).toList();

        return new ReportDetailResponse("conversion", "Conversión comercial",
                "convertedLeads / totalLeads y wonOpportunities / totalOpportunities (denominador explícito).",
                period, "COP", "crm", LocalDateTime.now().toString(), metrics, rows);
    }

    private ReportDetailResponse buildPipelineReport(String orgId, String period) {
        List<Opportunity> opps = opportunityRepository.findByOrganizationId(orgId).stream().filter(o -> !o.isArchived()).toList();
        BigDecimal weighted = CrmService.calculateWeightedPipeline(opps);
        BigDecimal grossOpen = opps.stream()
                .filter(o -> !"won".equalsIgnoreCase(o.getStage()) && !"lost".equalsIgnoreCase(o.getStage()))
                .map(o -> o.getValue() != null ? o.getValue() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);

        List<Map<String, Object>> rows = opps.stream().map(o -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", o.getId());
            r.put("name", o.getName());
            r.put("clientName", o.getClientName());
            r.put("stage", o.getStage());
            r.put("value", o.getValue());
            r.put("probability", o.getProbability());
            return r;
        }).toList();

        return new ReportDetailResponse("pipeline", "Cartera de oportunidades",
                "Suma ponderada = Σ(valor × probabilidad / 100) para oportunidades abiertas.",
                period, "COP", "crm", LocalDateTime.now().toString(),
                Map.of("openGrossPipeline", grossOpen, "weightedPipeline", weighted, "opportunityCount", opps.size()), rows);
    }

    private ReportDetailResponse buildSalesReport(String orgId, String period) {
        List<Opportunity> won = opportunityRepository.findByOrganizationId(orgId).stream()
                .filter(o -> !o.isArchived() && "won".equalsIgnoreCase(o.getStage())).toList();
        BigDecimal totalWon = won.stream().map(o -> o.getValue() != null ? o.getValue() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        List<Map<String, Object>> rows = won.stream().map(o -> Map.<String, Object>of(
                "id", o.getId(), "name", o.getName(), "clientName", o.getClientName() != null ? o.getClientName() : "",
                "value", o.getValue() != null ? o.getValue() : BigDecimal.ZERO)).toList();

        return new ReportDetailResponse("ventas", "Ventas cerradas", "Suma de oportunidades en etapa 'won'.",
                period, "COP", "crm", LocalDateTime.now().toString(),
                Map.of("wonCount", won.size(), "totalWonValue", totalWon), rows);
    }

    private ReportDetailResponse buildCashFlowReport(String orgId, String period, LocalDate fromDate) {
        List<FinanceRecord> records = financeRepository.findByOrganizationId(orgId).stream()
                .filter(r -> !r.getDate().isBefore(fromDate) && "confirmed".equalsIgnoreCase(r.getSource())).toList();
        BigDecimal income = records.stream().filter(r -> "incomes".equalsIgnoreCase(r.getType()))
                .map(FinanceRecord::getAmount).reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        BigDecimal expense = records.stream().filter(r -> "expenses".equalsIgnoreCase(r.getType()))
                .map(FinanceRecord::getAmount).reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        List<Map<String, Object>> rows = records.stream().map(r -> Map.<String, Object>of(
                "id", r.getId(), "type", r.getType(), "description", r.getDescription(),
                "amount", r.getAmount(), "date", r.getDate().toString())).toList();

        return new ReportDetailResponse("caja", "Flujo de caja confirmado",
                "Ingresos confirmados menos gastos confirmados (excluye proyecciones).",
                period, "COP", "finance", LocalDateTime.now().toString(),
                Map.of("confirmedIncome", income, "confirmedExpenses", expense, "netCashFlow", income.subtract(expense)), rows);
    }

    private ReportDetailResponse buildProfitabilityReport(String orgId, String period, LocalDate fromDate) {
        List<FinanceRecord> incomes = financeRepository.findByOrganizationId(orgId).stream()
                .filter(r -> !r.getDate().isBefore(fromDate) && "incomes".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getSource()))
                .toList();
        Map<String, BigDecimal> byClient = new LinkedHashMap<>();
        for (FinanceRecord r : incomes) {
            String client = r.getClientOrVendor() != null && !r.getClientOrVendor().isBlank() ? r.getClientOrVendor() : "General";
            byClient.merge(client, r.getAmount(), BigDecimal::add);
        }
        List<Map<String, Object>> rows = byClient.entrySet().stream()
                .map(e -> Map.<String, Object>of("client", e.getKey(), "confirmedRevenue", e.getValue())).toList();
        BigDecimal total = byClient.values().stream().reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);

        return new ReportDetailResponse("rentabilidad", "Ingresos confirmados por cliente",
                "Agrupación de ingresos confirmados por cliente en base caja.",
                period, "COP", "finance", LocalDateTime.now().toString(),
                Map.of("clientCount", byClient.size(), "totalConfirmedRevenue", total), rows);
    }

    private ReportDetailResponse buildProductivityReport(String orgId, String period) {
        List<Project> projects = projectRepository.findByOrganizationId(orgId);
        List<ProjectTask> tasks = taskRepository.findByOrganizationId(orgId);
        long completedTasks = tasks.stream().filter(t -> "done".equalsIgnoreCase(t.getStatus())).count();
        long overdueTasks = tasks.stream().filter(ProjectTask::isOverdue).count();
        Object completionRate = !tasks.isEmpty()
                ? BigDecimal.valueOf(completedTasks * 100.0 / tasks.size()).setScale(2, RoundingMode.HALF_UP)
                : null;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalProjects", projects.size());
        metrics.put("totalTasks", tasks.size());
        metrics.put("completedTasks", completedTasks);
        metrics.put("overdueTasks", overdueTasks);
        metrics.put("completionRate", completionRate);
        metrics.put("completionRateLabel", completionRate != null ? completionRate + "%" : "No aplicable");

        List<Map<String, Object>> rows = projects.stream().map(p -> Map.<String, Object>of(
                "id", p.getId(), "name", p.getName(), "status", p.getStatus(), "progress", p.getProgress())).toList();

        return new ReportDetailResponse("productividad", "Productividad y entregas",
                "Avance de proyectos y tasa de tareas completadas sobre el total.",
                period, "N/A", "projects", LocalDateTime.now().toString(), metrics, rows);
    }

    private void requireModule(TenantSecurityService.AccessContext ctx, String module) {
        if (!ctx.organization().hasModule(module)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "MODULE_NOT_ENABLED", "No tienes acceso al reporte porque el módulo '" + module + "' no está contratado.");
        }
    }
}
