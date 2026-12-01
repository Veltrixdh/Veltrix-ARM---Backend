package com.veltrix.suite.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;

public final class FinanceDtos {
    private FinanceDtos() {}

    public record MovementCreateRequest(
            @NotBlank(message = "La descripción es obligatoria.") String description,
            @NotNull(message = "El monto es obligatorio.") @DecimalMin(value = "0.01", message = "El monto debe ser mayor a cero.") BigDecimal amount,
            String source,
            LocalDate date,
            String category,
            String clientName,
            String vendor
    ) {}

    public record InvoiceCreateRequest(
            String description,
            @NotBlank(message = "El cliente es obligatorio.") String clientName,
            @NotNull(message = "El monto es obligatorio.") @DecimalMin(value = "0.01", message = "El monto debe ser mayor a cero.") BigDecimal amount,
            @NotNull(message = "La fecha de vencimiento es obligatoria.") LocalDate dueDate,
            String number,
            String status,
            String category
    ) {}

    public record PayInvoiceRequest(
            @NotBlank(message = "La referencia o evidencia de pago es obligatoria.") String paymentReference,
            LocalDate paymentDate
    ) {}

    public record BudgetUpsertRequest(
            @NotBlank(message = "La categoría es obligatoria.") String category,
            @NotBlank(message = "El periodo (AAAA-MM) es obligatorio.")
            @Pattern(regexp = "^\\d{4}-\\d{2}$", message = "El periodo debe tener formato AAAA-MM.") String period,
            @NotNull(message = "El monto es obligatorio.") @DecimalMin(value = "0.00", message = "El presupuesto no puede ser negativo.") BigDecimal amount
    ) {}

    public record BudgetVarianceResponse(
            String id,
            String category,
            String period,
            BigDecimal budgetAmount,
            BigDecimal confirmedSpent,
            BigDecimal projectedSpent,
            BigDecimal variance,
            BigDecimal variancePercent,
            String variancePercentLabel,
            int version
    ) {}
}
