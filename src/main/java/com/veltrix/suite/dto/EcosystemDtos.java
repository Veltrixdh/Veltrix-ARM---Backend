package com.veltrix.suite.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public final class EcosystemDtos {

    private EcosystemDtos() {}

    public record ConnectAppRequest(
            @NotBlank @Size(max = 64) String productKey,
            @Size(max = 32) String productVersion,
            @Size(max = 500) String scopes,
            Boolean standaloneMode
    ) {}

    public record AppConnectionView(
            String id,
            String organizationId,
            String productKey,
            String productVersion,
            String scopes,
            String status,
            boolean standaloneMode,
            LocalDateTime lastSuccessAt,
            String lastErrorRedacted,
            LocalDateTime createdAt
    ) {}

    public record PublishEventRequest(
            @NotBlank @Size(max = 128) String eventId,
            @NotBlank @Size(max = 120) String eventType,
            @Size(max = 16) String schemaVersion,
            @Size(max = 64) String resourceId,
            @Size(max = 64) String correlationId,
            String payloadJson,
            Boolean simulatePermanentFailure
    ) {}

    public record ReportHealthRequest(
            @NotBlank String status,
            @Size(max = 500) String errorSummary
    ) {}
}
