package com.veltrix.suite.controller;

import com.veltrix.suite.model.FinanceRecord;
import com.veltrix.suite.repository.FinanceRecordRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping({"/organizations/{organizationId}/finance", "/api/organizations/{organizationId}/finance"})
public class FinanceController {

    private final FinanceRecordRepository financeRepository;

    public FinanceController(FinanceRecordRepository financeRepository) {
        this.financeRepository = financeRepository;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getFinance(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {

        List<FinanceRecord> all = financeRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            all = all.stream()
                    .filter(r -> r.getDescription().toLowerCase().contains(query) ||
                            (r.getClientOrVendor() != null && r.getClientOrVendor().toLowerCase().contains(query)))
                    .collect(Collectors.toList());
        }

        List<Map<String, Object>> incomes = new ArrayList<>();
        List<Map<String, Object>> expenses = new ArrayList<>();
        List<Map<String, Object>> invoices = new ArrayList<>();
        List<Map<String, Object>> budgets = new ArrayList<>();

        BigDecimal confirmedIncome = BigDecimal.ZERO;
        BigDecimal estimatedIncome = BigDecimal.ZERO;
        BigDecimal confirmedExpenses = BigDecimal.ZERO;
        BigDecimal projectedExpenses = BigDecimal.ZERO;

        for (FinanceRecord r : all) {
            Map<String, Object> map = new HashMap<>();
            map.put("id", r.getId());
            map.put("organizationId", r.getOrganizationId());
            map.put("description", r.getDescription());
            map.put("amount", r.getAmount());
            map.put("source", r.getSource());
            map.put("date", r.getDate().toString());
            map.put("createdAt", r.getCreatedAt().toString());
            map.put("category", r.getCategory());

            if ("incomes".equalsIgnoreCase(r.getType())) {
                map.put("clientName", r.getClientOrVendor());
                incomes.add(map);
                if ("confirmed".equalsIgnoreCase(r.getSource())) {
                    confirmedIncome = confirmedIncome.add(r.getAmount());
                } else {
                    estimatedIncome = estimatedIncome.add(r.getAmount());
                }
            } else if ("expenses".equalsIgnoreCase(r.getType())) {
                map.put("vendorName", r.getClientOrVendor());
                expenses.add(map);
                if ("confirmed".equalsIgnoreCase(r.getSource())) {
                    confirmedExpenses = confirmedExpenses.add(r.getAmount());
                } else {
                    projectedExpenses = projectedExpenses.add(r.getAmount());
                }
            } else if ("invoices".equalsIgnoreCase(r.getType())) {
                map.put("clientName", r.getClientOrVendor());
                map.put("number", "INV-" + r.getId().replace("fin_", ""));
                map.put("status", r.getStatus());
                map.put("dueDate", r.getDate().toString());
                invoices.add(map);
            } else if ("budgets".equalsIgnoreCase(r.getType())) {
                budgets.add(map);
            }
        }

        BigDecimal cashFlow = confirmedIncome.subtract(confirmedExpenses);
        BigDecimal projectedProfit = cashFlow.add(estimatedIncome).subtract(projectedExpenses);

        List<Map<String, Object>> profitability = List.of(
                Map.of("name", "Atlas Labs", "revenue", 12850000.00),
                Map.of("name", "Banco Metropolitano", "revenue", 34500000.00),
                Map.of("name", "Retail Solutions", "revenue", 18400000.00)
        );

        Map<String, Object> summary = Map.of(
                "confirmedIncome", confirmedIncome,
                "estimatedIncome", estimatedIncome,
                "confirmedExpenses", confirmedExpenses,
                "projectedExpenses", projectedExpenses,
                "cashFlow", cashFlow,
                "projectedProfit", projectedProfit,
                "profitability", profitability
        );

        Map<String, Object> pageInfo = Map.of("limit", limit, "offset", 0, "total", all.size(), "hasMore", false);
        Map<String, Object> page = Map.of("incomes", pageInfo, "expenses", pageInfo, "invoices", pageInfo);

        Map<String, Object> response = new HashMap<>();
        response.put("summary", summary);
        response.put("page", page);
        response.put("incomes", incomes);
        response.put("expenses", expenses);
        response.put("invoices", invoices);
        response.put("budgets", budgets);

        return ResponseEntity.ok(response);
    }

    @GetMapping("/daily")
    public ResponseEntity<Map<String, Object>> getFinanceDaily(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "2026-01-01") String from) {

        List<FinanceRecord> records = financeRepository.findByOrganizationId(organizationId);

        List<Map<String, Object>> dailyIncomes = records.stream()
                .filter(r -> "incomes".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getSource()))
                .map(r -> Map.of("date", r.getDate().toString(), "amount", (Object) r.getAmount(), "source", "confirmed"))
                .collect(Collectors.toList());

        List<Map<String, Object>> dailyExpenses = records.stream()
                .filter(r -> "expenses".equalsIgnoreCase(r.getType()) && "confirmed".equalsIgnoreCase(r.getSource()))
                .map(r -> Map.of("date", r.getDate().toString(), "amount", (Object) r.getAmount(), "source", "confirmed"))
                .collect(Collectors.toList());

        return ResponseEntity.ok(Map.of("incomes", dailyIncomes, "expenses", dailyExpenses));
    }

    @PostMapping("/incomes")
    public ResponseEntity<?> createIncome(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {
        return createRecord(organizationId, "incomes", body);
    }

    @PostMapping("/expenses")
    public ResponseEntity<?> createExpense(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {
        return createRecord(organizationId, "expenses", body);
    }

    @PostMapping("/invoices")
    public ResponseEntity<?> createInvoice(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {
        return createRecord(organizationId, "invoices", body);
    }

    private ResponseEntity<?> createRecord(String organizationId, String type, Map<String, Object> body) {
        String id = "fin_" + UUID.randomUUID().toString().substring(0, 8);
        String description = (String) body.getOrDefault("description", "Registro financiero");
        BigDecimal amount = new BigDecimal(body.getOrDefault("amount", 0).toString());
        String source = (String) body.getOrDefault("source", "confirmed");
        String status = (String) body.getOrDefault("status", "confirmed");
        String clientOrVendor = (String) (body.containsKey("clientName") ? body.get("clientName") : body.get("vendor"));
        String category = (String) body.getOrDefault("category", "General");
        LocalDate date = body.get("date") != null ? LocalDate.parse((String) body.get("date")) : LocalDate.now();

        FinanceRecord record = new FinanceRecord(id, organizationId, description, amount, type, source, status, clientOrVendor, category, date);
        financeRepository.save(record);
        return ResponseEntity.status(HttpStatus.CREATED).body(record);
    }

    @DeleteMapping("/incomes/{id}")
    public ResponseEntity<?> deleteIncome(@PathVariable String id) {
        financeRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/expenses/{id}")
    public ResponseEntity<?> deleteExpense(@PathVariable String id) {
        financeRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/invoices/{id}")
    public ResponseEntity<?> deleteInvoice(@PathVariable String id) {
        financeRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
