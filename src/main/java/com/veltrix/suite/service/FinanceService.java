package com.veltrix.suite.service;

import com.veltrix.suite.dto.FinanceDtos.*;
import com.veltrix.suite.model.Budget;
import com.veltrix.suite.model.FinanceRecord;
import com.veltrix.suite.repository.BudgetRepository;
import com.veltrix.suite.repository.FinanceRecordRepository;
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
import java.util.stream.Collectors;

@Service
public class FinanceService {

    private static final ZoneId BOGOTA_ZONE = ZoneId.of("America/Bogota");
    private static final Set<String> VALID_SOURCES = Set.of("confirmed", "estimated", "projected");
    private static final Set<String> VALID_INVOICE_STATUSES = Set.of("draft", "sent", "paid", "overdue", "cancelled");
    private static final String FISCAL_NOTICE = "Registro interno de control; no equivale a facturación electrónica fiscal.";

    private final FinanceRecordRepository financeRepository;
    private final BudgetRepository budgetRepository;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    public FinanceService(
            FinanceRecordRepository financeRepository,
            BudgetRepository budgetRepository,
            TenantSecurityService tenantSecurity,
            AuditService auditService) {
        this.financeRepository = financeRepository;
        this.budgetRepository = budgetRepository;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getFinanceOverview(String organizationId, int limit, int offset, String q, LocalDate from, LocalDate to) {
        tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:read");
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);

        List<FinanceRecord> all = financeRepository.findByOrganizationId(organizationId).stream()
                .filter(r -> from == null || !r.getDate().isBefore(from))
                .filter(r -> to == null || !r.getDate().isAfter(to))
                .filter(r -> {
                    if (q == null || q.isBlank()) return true;
                    String query = q.toLowerCase();
                    return r.getDescription().toLowerCase().contains(query)
                            || (r.getClientOrVendor() != null && r.getClientOrVendor().toLowerCase().contains(query))
                            || (r.getInvoiceNumber() != null && r.getInvoiceNumber().toLowerCase().contains(query));
                })
                .toList();

        List<Map<String, Object>> incomes = new ArrayList<>();
        List<Map<String, Object>> expenses = new ArrayList<>();
        List<Map<String, Object>> invoices = new ArrayList<>();

        BigDecimal confirmedIncome = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal estimatedIncome = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal confirmedExpenses = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal projectedExpenses = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        Map<String, BigDecimal> revByClient = new LinkedHashMap<>();

        LocalDate today = LocalDate.now(BOGOTA_ZONE);

        for (FinanceRecord r : all) {
            if ("incomes".equalsIgnoreCase(r.getType())) {
                incomes.add(toRecordMap(r, today));
                if ("confirmed".equalsIgnoreCase(r.getSource())) {
                    confirmedIncome = confirmedIncome.add(r.getAmount());
                    String client = r.getClientOrVendor() != null && !r.getClientOrVendor().isBlank() ? r.getClientOrVendor() : "General";
                    revByClient.merge(client, r.getAmount(), BigDecimal::add);
                } else {
                    estimatedIncome = estimatedIncome.add(r.getAmount());
                }
            } else if ("expenses".equalsIgnoreCase(r.getType())) {
                expenses.add(toRecordMap(r, today));
                if ("confirmed".equalsIgnoreCase(r.getSource())) {
                    confirmedExpenses = confirmedExpenses.add(r.getAmount());
                } else {
                    projectedExpenses = projectedExpenses.add(r.getAmount());
                }
            } else if ("invoices".equalsIgnoreCase(r.getType())) {
                invoices.add(toRecordMap(r, today));
            }
        }

        // Strict cash basis: projections NEVER enter real cashFlow (FIN-02-CA01)
        BigDecimal cashFlow = confirmedIncome.subtract(confirmedExpenses);
        BigDecimal projectedProfit = cashFlow.add(estimatedIncome).subtract(projectedExpenses);

        List<Map<String, Object>> profitability = revByClient.entrySet().stream()
                .map(e -> Map.<String, Object>of("name", e.getKey(), "revenue", e.getValue()))
                .toList();

        List<BudgetVarianceResponse> budgets = computeBudgetVariance(organizationId, null, all);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("confirmedIncome", confirmedIncome);
        summary.put("estimatedIncome", estimatedIncome);
        summary.put("confirmedExpenses", confirmedExpenses);
        summary.put("projectedExpenses", projectedExpenses);
        summary.put("cashFlow", cashFlow);
        summary.put("projectedProfit", projectedProfit);
        summary.put("currency", "COP");
        summary.put("methodology", "cash_basis");
        summary.put("fiscalNotice", FISCAL_NOTICE);
        summary.put("profitability", profitability);

        Map<String, Object> page = Map.of(
                "incomes", pageInfo(incomes.size(), safeLimit, safeOffset),
                "expenses", pageInfo(expenses.size(), safeLimit, safeOffset),
                "invoices", pageInfo(invoices.size(), safeLimit, safeOffset)
        );

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("summary", summary);
        response.put("page", page);
        response.put("incomes", paginate(incomes, safeLimit, safeOffset));
        response.put("expenses", paginate(expenses, safeLimit, safeOffset));
        response.put("invoices", paginate(invoices, safeLimit, safeOffset));
        response.put("budgets", budgets);
        return response;
    }

    /**
     * Daily confirmed cash series grouped by date (FIN-02-CA02).
     * Never includes estimated/projected or double-counts paid invoices.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getFinanceDaily(String organizationId, LocalDate from, LocalDate to) {
        tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:read");
        List<FinanceRecord> records = financeRepository.findByOrganizationId(organizationId).stream()
                .filter(r -> "confirmed".equalsIgnoreCase(r.getSource()))
                .filter(r -> from == null || !r.getDate().isBefore(from))
                .filter(r -> to == null || !r.getDate().isAfter(to))
                .toList();

        Map<LocalDate, BigDecimal> incomeByDay = new TreeMap<>();
        Map<LocalDate, BigDecimal> expenseByDay = new TreeMap<>();
        for (FinanceRecord r : records) {
            if ("incomes".equalsIgnoreCase(r.getType())) {
                incomeByDay.merge(r.getDate(), r.getAmount(), BigDecimal::add);
            } else if ("expenses".equalsIgnoreCase(r.getType())) {
                expenseByDay.merge(r.getDate(), r.getAmount(), BigDecimal::add);
            }
        }

        List<Map<String, Object>> dailyIncomes = incomeByDay.entrySet().stream()
                .map(e -> Map.<String, Object>of("date", e.getKey().toString(), "amount", e.getValue(), "source", "confirmed"))
                .toList();
        List<Map<String, Object>> dailyExpenses = expenseByDay.entrySet().stream()
                .map(e -> Map.<String, Object>of("date", e.getKey().toString(), "amount", e.getValue(), "source", "confirmed"))
                .toList();

        return Map.of(
                "timezone", BOGOTA_ZONE.getId(),
                "currency", "COP",
                "incomes", dailyIncomes,
                "expenses", dailyExpenses
        );
    }

    @Transactional
    public Map<String, Object> createMovement(String organizationId, String type, MovementCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        String source = req.source() != null && !req.source().isBlank() ? req.source().trim().toLowerCase() : "confirmed";
        if (!VALID_SOURCES.contains(source)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SOURCE", "Fuente inválida. Usa confirmed, estimated o projected.");
        }
        String id = "fin_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String clientOrVendor = "incomes".equals(type) ? req.clientName() : (req.vendor() != null ? req.vendor() : req.clientName());
        LocalDate date = req.date() != null ? req.date() : LocalDate.now(BOGOTA_ZONE);

        FinanceRecord record = new FinanceRecord(id, organizationId, req.description().trim(),
                req.amount().setScale(2, RoundingMode.HALF_UP), type, source, source,
                clientOrVendor, req.category() != null && !req.category().isBlank() ? req.category().trim() : "General", date);
        financeRepository.save(record);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), type + ".create", "finance", id,
                "Movimiento registrado: " + type + " " + record.getAmount() + " COP (" + source + ")");
        return toRecordMap(record, LocalDate.now(BOGOTA_ZONE));
    }

    @Transactional
    public Map<String, Object> createInvoice(String organizationId, InvoiceCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        String normalizedStatus = normalizeInvoiceStatus(req.status());
        if ("paid".equals(normalizedStatus)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "USE_PAY_ENDPOINT", "Para marcar una factura como pagada registra primero el pago con evidencia.");
        }

        String id = "fin_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String number = (req.number() != null && !req.number().isBlank())
                ? req.number().trim().toUpperCase()
                : "INV-" + LocalDate.now(BOGOTA_ZONE).getYear() + "-" + id.substring(4, 10).toUpperCase();

        // Unique invoice number per tenant (FIN-03-CA01)
        boolean duplicateNumber = financeRepository.findByOrganizationId(organizationId).stream()
                .filter(r -> "invoices".equalsIgnoreCase(r.getType()))
                .anyMatch(r -> number.equalsIgnoreCase(r.getInvoiceNumber()));
        if (duplicateNumber) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_INVOICE_NUMBER", "Ya existe una factura con el número " + number + " en tu organización.");
        }

        String description = req.description() != null && !req.description().isBlank()
                ? req.description().trim()
                : "Factura " + number + " - " + req.clientName().trim();

        FinanceRecord inv = new FinanceRecord(id, organizationId, description,
                req.amount().setScale(2, RoundingMode.HALF_UP), "invoices", "projected", normalizedStatus,
                req.clientName().trim(), req.category() != null ? req.category().trim() : "Facturación", req.dueDate());
        inv.setInvoiceNumber(number);
        financeRepository.save(inv);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "invoice.create", "finance", id,
                "Factura creada número=" + number + " monto=" + inv.getAmount() + " COP");
        return toRecordMap(inv, LocalDate.now(BOGOTA_ZONE));
    }

    /**
     * Marks invoice paid with mandatory paymentReference and creates ONE linked confirmed income idempotently (FIN-03-CA02).
     */
    @Transactional
    public Map<String, Object> payInvoice(String organizationId, String invoiceId, PayInvoiceRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        FinanceRecord inv = financeRepository.findById(invoiceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVOICE_NOT_FOUND", "Factura no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, inv.getOrganizationId(), ctx, "finance", invoiceId);

        if (!"invoices".equalsIgnoreCase(inv.getType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NOT_AN_INVOICE", "El registro indicado no es una factura.");
        }
        if ("cancelled".equalsIgnoreCase(inv.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "INVOICE_CANCELLED", "No se puede pagar una factura anulada.");
        }

        // Idempotency: if already paid, do NOT create a second income (zero double-counting!)
        if ("paid".equalsIgnoreCase(inv.getStatus())) {
            FinanceRecord linked = financeRepository.findByOrganizationId(organizationId).stream()
                    .filter(r -> invoiceId.equals(r.getLinkedInvoiceId()))
                    .findFirst().orElse(null);
            return Map.of(
                    "invoice", toRecordMap(inv, LocalDate.now(BOGOTA_ZONE)),
                    "linkedIncomeId", linked != null ? linked.getId() : "",
                    "idempotentReplay", true
            );
        }

        inv.setStatus("paid");
        inv.setPaymentReference(req.paymentReference().trim());
        inv.setVersion(inv.getVersion() + 1);
        financeRepository.save(inv);

        String incomeId = "fin_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        LocalDate payDate = req.paymentDate() != null ? req.paymentDate() : LocalDate.now(BOGOTA_ZONE);
        FinanceRecord income = new FinanceRecord(incomeId, organizationId,
                "Cobro factura " + (inv.getInvoiceNumber() != null ? inv.getInvoiceNumber() : inv.getId()),
                inv.getAmount(), "incomes", "confirmed", "confirmed",
                inv.getClientOrVendor(), inv.getCategory(), payDate);
        income.setLinkedInvoiceId(inv.getId());
        income.setPaymentReference(req.paymentReference().trim());
        financeRepository.save(income);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "invoice.pay", "finance", invoiceId, "Factura marcada pagada; ingreso vinculado=" + incomeId + " ref=" + req.paymentReference().trim());

        return Map.of(
                "invoice", toRecordMap(inv, LocalDate.now(BOGOTA_ZONE)),
                "linkedIncomeId", incomeId,
                "idempotentReplay", false
        );
    }

    @Transactional
    public Map<String, Object> cancelInvoice(String organizationId, String invoiceId, String reason) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        FinanceRecord inv = financeRepository.findById(invoiceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVOICE_NOT_FOUND", "Factura no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, inv.getOrganizationId(), ctx, "finance", invoiceId);
        if ("paid".equalsIgnoreCase(inv.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "INVOICE_ALREADY_PAID", "No se puede anular una factura ya pagada.");
        }
        inv.setStatus("cancelled");
        inv.setVersion(inv.getVersion() + 1);
        financeRepository.save(inv);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "invoice.cancel", "finance", invoiceId, "Factura anulada; motivo=" + (reason != null ? reason : "Sin motivo"));
        return toRecordMap(inv, LocalDate.now(BOGOTA_ZONE));
    }

    @Transactional
    public Map<String, Object> updateRecord(String organizationId, String id, Map<String, Object> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        FinanceRecord r = financeRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "FINANCE_RECORD_NOT_FOUND", "Registro financiero no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, r.getOrganizationId(), ctx, "finance", id);

        if (body.get("description") != null) r.setDescription(body.get("description").toString().trim());
        if (body.get("amount") != null) {
            BigDecimal amount = new BigDecimal(body.get("amount").toString());
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", "El monto debe ser mayor a cero.");
            }
            r.setAmount(amount.setScale(2, RoundingMode.HALF_UP));
        }
        if (body.get("source") != null) {
            String s = body.get("source").toString().trim().toLowerCase();
            if (!VALID_SOURCES.contains(s)) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SOURCE", "Fuente inválida.");
            r.setSource(s);
        }
        if (body.get("status") != null && "invoices".equalsIgnoreCase(r.getType())) {
            r.setStatus(normalizeInvoiceStatus(body.get("status").toString()));
        }
        if (body.get("category") != null) r.setCategory(body.get("category").toString().trim());
        if (body.get("clientName") != null) r.setClientOrVendor(body.get("clientName").toString().trim());
        if (body.get("vendor") != null) r.setClientOrVendor(body.get("vendor").toString().trim());
        if (body.get("date") != null) r.setDate(LocalDate.parse(body.get("date").toString()));
        if (body.get("dueDate") != null) r.setDate(LocalDate.parse(body.get("dueDate").toString()));
        r.setVersion(r.getVersion() + 1);
        financeRepository.save(r);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "finance.update", "finance", id, "Registro financiero actualizado");
        return toRecordMap(r, LocalDate.now(BOGOTA_ZONE));
    }

    @Transactional
    public void deleteRecord(String organizationId, String id) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        FinanceRecord r = financeRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "FINANCE_RECORD_NOT_FOUND", "Registro financiero no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, r.getOrganizationId(), ctx, "finance", id);
        financeRepository.delete(r);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "finance.delete", "finance", id, "Registro financiero eliminado");
    }

    // ── FIN-04: Budgets & Variance ───────────────────────────────────────
    @Transactional
    public BudgetVarianceResponse upsertBudget(String organizationId, BudgetUpsertRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:write");
        String category = req.category().trim();
        String period = req.period().trim();
        BigDecimal amount = req.amount().setScale(2, RoundingMode.HALF_UP);

        Budget budget = budgetRepository.findByOrganizationIdAndCategoryIgnoreCaseAndPeriod(organizationId, category, period)
                .map(existing -> {
                    existing.setAmount(amount);
                    existing.setVersion(existing.getVersion() + 1);
                    existing.setUpdatedBy(ctx.user().getEmail());
                    existing.setUpdatedAt(LocalDateTime.now());
                    return existing;
                })
                .orElseGet(() -> new Budget("bdg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                        organizationId, category, period, amount, ctx.user().getEmail()));

        budgetRepository.save(budget);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "budget.upsert", "finance", budget.getId(), "Presupuesto " + category + " (" + period + ")=" + amount + " v" + budget.getVersion());

        List<FinanceRecord> all = financeRepository.findByOrganizationId(organizationId);
        return calculateSingleBudgetVariance(budget, all);
    }

    @Transactional(readOnly = true)
    public List<BudgetVarianceResponse> getBudgetVariance(String organizationId, String period) {
        tenantSecurity.requireOrgAccess(organizationId, "finance", "finance:read");
        List<FinanceRecord> all = financeRepository.findByOrganizationId(organizationId);
        return computeBudgetVariance(organizationId, period, all);
    }

    @Transactional(readOnly = true)
    public String exportFinanceCsv(String organizationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "finance", "reports:export");
        List<FinanceRecord> all = financeRepository.findByOrganizationId(organizationId);
        StringBuilder sb = new StringBuilder("id,type,description,amount,currency,source,status,client_or_vendor,category,date,invoice_number\n");
        for (FinanceRecord r : all) {
            sb.append(CsvSanitizer.cell(r.getId())).append(',')
              .append(CsvSanitizer.cell(r.getType())).append(',')
              .append(CsvSanitizer.cell(r.getDescription())).append(',')
              .append(CsvSanitizer.cell(r.getAmount())).append(',')
              .append(CsvSanitizer.cell(r.getCurrency())).append(',')
              .append(CsvSanitizer.cell(r.getSource())).append(',')
              .append(CsvSanitizer.cell(r.getStatus())).append(',')
              .append(CsvSanitizer.cell(r.getClientOrVendor())).append(',')
              .append(CsvSanitizer.cell(r.getCategory())).append(',')
              .append(CsvSanitizer.cell(r.getDate())).append(',')
              .append(CsvSanitizer.cell(r.getInvoiceNumber())).append('\n');
        }
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "finance.export", "finance", organizationId, "Exportación CSV de finanzas (" + all.size() + " filas)");
        return sb.toString();
    }

    private List<BudgetVarianceResponse> computeBudgetVariance(String organizationId, String period, List<FinanceRecord> all) {
        List<Budget> budgets = (period != null && !period.isBlank())
                ? budgetRepository.findByOrganizationIdAndPeriod(organizationId, period)
                : budgetRepository.findByOrganizationId(organizationId);
        return budgets.stream().map(b -> calculateSingleBudgetVariance(b, all)).toList();
    }

    public static BudgetVarianceResponse calculateSingleBudgetVariance(Budget b, List<FinanceRecord> records) {
        BigDecimal confirmedSpent = records.stream()
                .filter(r -> "expenses".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getSource()))
                .filter(r -> b.getCategory().equalsIgnoreCase(r.getCategory()))
                .filter(r -> r.getDate().toString().startsWith(b.getPeriod()))
                .map(FinanceRecord::getAmount)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);

        BigDecimal projectedSpent = records.stream()
                .filter(r -> "expenses".equalsIgnoreCase(r.getType()) && !"confirmed".equalsIgnoreCase(r.getSource()))
                .filter(r -> b.getCategory().equalsIgnoreCase(r.getCategory()))
                .filter(r -> r.getDate().toString().startsWith(b.getPeriod()))
                .map(FinanceRecord::getAmount)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);

        BigDecimal variance = confirmedSpent.subtract(b.getAmount());
        BigDecimal variancePct = null;
        String pctLabel = "No aplicable";
        if (b.getAmount().compareTo(BigDecimal.ZERO) > 0) {
            variancePct = variance.multiply(BigDecimal.valueOf(100)).divide(b.getAmount(), 2, RoundingMode.HALF_UP);
            pctLabel = (variancePct.signum() > 0 ? "+" : "") + variancePct + "%";
        }

        return new BudgetVarianceResponse(
                b.getId(), b.getCategory(), b.getPeriod(), b.getAmount(),
                confirmedSpent, projectedSpent, variance, variancePct, pctLabel, b.getVersion()
        );
    }

    private String normalizeInvoiceStatus(String raw) {
        if (raw == null || raw.isBlank()) return "draft";
        String s = raw.trim().toLowerCase();
        if ("issued".equals(s)) return "sent";
        if (!VALID_INVOICE_STATUSES.contains(s)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INVOICE_STATUS", "Estado de factura inválido: " + raw);
        }
        return s;
    }

    private Map<String, Object> toRecordMap(FinanceRecord r, LocalDate today) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", r.getId());
        map.put("organizationId", r.getOrganizationId());
        map.put("description", r.getDescription());
        map.put("amount", r.getAmount());
        map.put("currency", r.getCurrency());
        map.put("source", r.getSource());
        map.put("date", r.getDate().toString());
        map.put("createdAt", r.getCreatedAt().toString());
        map.put("category", r.getCategory());
        map.put("version", r.getVersion());

        if ("incomes".equalsIgnoreCase(r.getType())) {
            map.put("clientName", r.getClientOrVendor());
            map.put("linkedInvoiceId", r.getLinkedInvoiceId());
        } else if ("expenses".equalsIgnoreCase(r.getType())) {
            map.put("vendorName", r.getClientOrVendor());
        } else if ("invoices".equalsIgnoreCase(r.getType())) {
            String effectiveStatus = r.getStatus();
            if (("sent".equalsIgnoreCase(effectiveStatus) || "issued".equalsIgnoreCase(effectiveStatus))
                    && r.getDate().isBefore(today)) {
                effectiveStatus = "overdue";
            }
            map.put("clientName", r.getClientOrVendor());
            map.put("number", r.getInvoiceNumber() != null ? r.getInvoiceNumber() : "INV-" + r.getId().replace("fin_", ""));
            map.put("status", effectiveStatus);
            map.put("dueDate", r.getDate().toString());
            map.put("paymentReference", r.getPaymentReference());
            map.put("fiscalNotice", FISCAL_NOTICE);
        }
        return map;
    }

    private Map<String, Object> pageInfo(int total, int limit, int offset) {
        return Map.of("limit", limit, "offset", offset, "total", total, "hasMore", offset + limit < total);
    }

    private List<Map<String, Object>> paginate(List<Map<String, Object>> list, int limit, int offset) {
        return list.stream().skip(offset).limit(limit).collect(Collectors.toList());
    }
}
