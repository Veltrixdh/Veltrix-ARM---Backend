package com.veltrix.suite.controller;

import com.veltrix.suite.dto.DashboardAndReportDtos.ReportDetailResponse;
import com.veltrix.suite.service.ReportService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}/reports", "/api/organizations/{organizationId}/reports"})
public class ReportsController {

    private final ReportService reportService;

    public ReportsController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listReports(@PathVariable String organizationId) {
        return ResponseEntity.ok(reportService.listAvailableReports(organizationId));
    }

    @GetMapping("/{key}")
    public ResponseEntity<ReportDetailResponse> getReport(
            @PathVariable String organizationId,
            @PathVariable String key,
            @RequestParam(defaultValue = "30d") String period) {
        return ResponseEntity.ok(reportService.getReport(organizationId, key, period));
    }

    @GetMapping(value = "/{key}/export.csv", produces = "text/csv")
    public ResponseEntity<String> exportReportCsv(
            @PathVariable String organizationId,
            @PathVariable String key,
            @RequestParam(defaultValue = "30d") String period) {
        String csv = reportService.exportReportCsv(organizationId, key, period);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"veltrix-report-" + key + "-" + period + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv);
    }
}
