package com.veltrix.suite.controller;

import com.veltrix.suite.dto.FinanceDtos.*;
import com.veltrix.suite.service.FinanceService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}/finance", "/api/organizations/{organizationId}/finance"})
public class FinanceController {

    private final FinanceService financeService;

    public FinanceController(FinanceService financeService) {
        this.financeService = financeService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getFinance(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        return ResponseEntity.ok(financeService.getFinanceOverview(organizationId, limit, offset, q, from, to));
    }

    @GetMapping("/daily")
    public ResponseEntity<Map<String, Object>> getFinanceDaily(
            @PathVariable String organizationId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        return ResponseEntity.ok(financeService.getFinanceDaily(organizationId, from, to));
    }

    @PostMapping("/incomes")
    public ResponseEntity<Map<String, Object>> createIncome(
            @PathVariable String organizationId,
            @Valid @RequestBody MovementCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(financeService.createMovement(organizationId, "incomes", request));
    }

    @PostMapping("/expenses")
    public ResponseEntity<Map<String, Object>> createExpense(
            @PathVariable String organizationId,
            @Valid @RequestBody MovementCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(financeService.createMovement(organizationId, "expenses", request));
    }

    @PostMapping("/invoices")
    public ResponseEntity<Map<String, Object>> createInvoice(
            @PathVariable String organizationId,
            @Valid @RequestBody InvoiceCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(financeService.createInvoice(organizationId, request));
    }

    @PostMapping("/invoices/{id}/pay")
    public ResponseEntity<Map<String, Object>> payInvoice(
            @PathVariable String organizationId,
            @PathVariable String id,
            @Valid @RequestBody PayInvoiceRequest request) {
        return ResponseEntity.ok(financeService.payInvoice(organizationId, id, request));
    }

    @PostMapping("/invoices/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancelInvoice(
            @PathVariable String organizationId,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, String> body) {
        return ResponseEntity.ok(financeService.cancelInvoice(organizationId, id, body != null ? body.get("reason") : null));
    }

    @RequestMapping(value = {"/incomes/{id}", "/expenses/{id}", "/invoices/{id}"}, method = {RequestMethod.PATCH, RequestMethod.PUT})
    public ResponseEntity<Map<String, Object>> updateRecord(
            @PathVariable String organizationId,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        return ResponseEntity.ok(financeService.updateRecord(organizationId, id, body));
    }

    @DeleteMapping({"/incomes/{id}", "/expenses/{id}", "/invoices/{id}"})
    public ResponseEntity<Void> deleteRecord(@PathVariable String organizationId, @PathVariable String id) {
        financeService.deleteRecord(organizationId, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/budgets")
    public ResponseEntity<Map<String, List<BudgetVarianceResponse>>> listBudgets(
            @PathVariable String organizationId,
            @RequestParam(required = false) String period) {
        return ResponseEntity.ok(Map.of("budgets", financeService.getBudgetVariance(organizationId, period)));
    }

    @PostMapping("/budgets")
    public ResponseEntity<BudgetVarianceResponse> upsertBudget(
            @PathVariable String organizationId,
            @Valid @RequestBody BudgetUpsertRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(financeService.upsertBudget(organizationId, request));
    }

    @GetMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<String> exportCsv(@PathVariable String organizationId) {
        String csv = financeService.exportFinanceCsv(organizationId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"veltrix-finance-" + organizationId + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv);
    }
}
