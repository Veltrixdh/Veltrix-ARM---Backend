package com.veltrix.suite.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class DashboardAndReportDtos {
    private DashboardAndReportDtos() {}

    public record ScenarioRequest(
            @Min(value = 0, message = "Las oportunidades no pueden ser negativas.") Integer opportunities,
            @NotNull(message = "La tasa de conversión es obligatoria.")
            @DecimalMin(value = "0.0", message = "La tasa de conversión debe estar entre 0 y 100.")
            @DecimalMax(value = "100.0", message = "La tasa de conversión debe estar entre 0 y 100.") BigDecimal conversionRate,
            @NotNull(message = "El ticket promedio es obligatorio.")
            @DecimalMin(value = "0.0", message = "El ticket promedio no puede ser negativo.") BigDecimal averageDeal,
            @NotNull(message = "Los costos mensuales son obligatorios.")
            @DecimalMin(value = "0.0", message = "Los costos mensuales no pueden ser negativos.") BigDecimal monthlyExpenses,
            @DecimalMin(value = "0.0", message = "El costo adicional no puede ser negativo.") BigDecimal extraHiringCost
    ) {}

    public record ScenarioResponse(
            boolean simulated,
            String currency,
            int opportunities,
            BigDecimal conversionRate,
            BigDecimal averageDeal,
            BigDecimal totalCosts,
            long projectedClosures,
            BigDecimal projectedRevenue,
            BigDecimal projectedResult,
            String assumptions
    ) {}

    public record OperationalActionCreateRequest(
            @NotBlank(message = "El título de la acción es obligatorio.") String title,
            String description,
            String assigneeUserId,
            String priority,
            String idempotencyKey
    ) {}

    public record OperationalActionResponse(
            String id,
            String title,
            String description,
            String assigneeUserId,
            String assigneeName,
            String priority,
            String status,
            String createdBy,
            String createdAt,
            String resolvedAt
    ) {}

    public record ReportDetailResponse(
            String key,
            String title,
            String definition,
            String period,
            String currency,
            String source,
            String calculatedAt,
            Map<String, Object> metrics,
            List<Map<String, Object>> rows
    ) {}
}
