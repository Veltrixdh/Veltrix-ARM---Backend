package com.veltrix.suite.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public final class IntegrationDtos {

    private IntegrationDtos() {}

    public record UpsertIntegrationRequest(
            @NotBlank @Size(max = 64) String kind,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 500) String endpoint,
            @Size(max = 200) String accountLabel,
            @Size(max = 500) String secret
    ) {}

    public record IntegrationView(
            String id,
            String organizationId,
            String kind,
            String name,
            String endpoint,
            String accountLabel,
            boolean secretConfigured,
            String status,
            LocalDateTime lastCheckedAt,
            String lastErrorRedacted,
            LocalDateTime createdAt
    ) {}

    public record OutboundWebhookRequest(
            @NotBlank @Size(max = 120) String eventType,
            String payloadJson
    ) {}

    public record CsvImportRequest(
            @NotBlank String csvContent
    ) {}
}
