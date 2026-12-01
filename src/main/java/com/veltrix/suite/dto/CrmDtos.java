package com.veltrix.suite.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class CrmDtos {
    private CrmDtos() {}

    public record LeadCreateRequest(
            @NotBlank(message = "El nombre del lead es obligatorio.") String name,
            @NotBlank(message = "El correo del lead es obligatorio.") @Email(message = "Formato de correo inválido.") String email,
            @NotBlank(message = "La empresa es obligatoria.") String company,
            @NotBlank(message = "El origen es obligatorio.") String source,
            String campaign,
            String stage,
            @Min(value = 0, message = "La puntuación debe estar entre 0 y 100.")
            @Max(value = 100, message = "La puntuación debe estar entre 0 y 100.") Integer score,
            String nextAction
    ) {}

    public record LeadUpdateRequest(
            String name,
            @Email(message = "Formato de correo inválido.") String email,
            String company,
            String source,
            String campaign,
            String stage,
            @Min(0) @Max(100) Integer score,
            String nextAction,
            String lossReason,
            Long version
    ) {}

    public record LeadResponse(
            String id,
            String organizationId,
            String name,
            String email,
            String company,
            String source,
            String campaign,
            String stage,
            int score,
            List<String> scoreReasons,
            String nextAction,
            String lossReason,
            String convertedOpportunityId,
            long version,
            List<String> tags,
            Map<String, String> customFields,
            String createdAt
    ) {}

    public record OpportunityCreateRequest(
            @NotBlank(message = "El nombre de la oportunidad es obligatorio.") String name,
            @NotBlank(message = "El nombre del cliente es obligatorio.") String clientName,
            @NotNull(message = "El valor es obligatorio.") @DecimalMin(value = "0.00", message = "El valor no puede ser negativo.") BigDecimal value,
            String stage,
            @Min(value = 0, message = "La probabilidad debe estar entre 0 y 100.")
            @Max(value = 100, message = "La probabilidad debe estar entre 0 y 100.") Integer probability,
            LocalDate expectedCloseDate,
            String lossReason
    ) {}

    public record OpportunityUpdateRequest(
            String name,
            String clientName,
            @DecimalMin(value = "0.00", message = "El valor no puede ser negativo.") BigDecimal value,
            String stage,
            @Min(0) @Max(100) Integer probability,
            LocalDate expectedCloseDate,
            String lossReason,
            Long version
    ) {}

    public record OpportunityResponse(
            String id,
            String organizationId,
            String name,
            String clientName,
            BigDecimal value,
            BigDecimal weightedValue,
            String stage,
            int probability,
            LocalDate expectedCloseDate,
            String leadId,
            String lossReason,
            String closedAt,
            boolean archived,
            long version,
            String createdAt
    ) {}

    public record ContactCreateRequest(
            @NotBlank(message = "El nombre del contacto es obligatorio.") String name,
            @NotBlank(message = "El correo es obligatorio.") @Email(message = "Formato de correo inválido.") String email,
            String phone,
            String company,
            String ownerUserId,
            Boolean doNotContact
    ) {}

    public record ContactResponse(
            String id,
            String organizationId,
            String name,
            String email,
            String phone,
            String company,
            String ownerUserId,
            boolean doNotContact,
            String createdAt
    ) {}

    public record ActivityCreateRequest(
            String leadId,
            String contactId,
            String opportunityId,
            String channel,
            @NotBlank(message = "El resumen de la actividad es obligatorio.") String summary
    ) {}

    public record ActivityResponse(
            String id,
            String leadId,
            String contactId,
            String opportunityId,
            String channel,
            String summary,
            String actorId,
            String actorEmail,
            String occurredAt
    ) {}

    public record MergeContactsRequest(
            @NotBlank(message = "El contacto origen es obligatorio.") String sourceContactId,
            @NotBlank(message = "El contacto destino es obligatorio.") String targetContactId,
            String reason
    ) {}
}
