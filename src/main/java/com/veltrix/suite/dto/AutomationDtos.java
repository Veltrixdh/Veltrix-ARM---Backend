package com.veltrix.suite.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

public final class AutomationDtos {

    private AutomationDtos() {}

    public record CreateAutomationRequest(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 100) String triggerEvent,
            @Size(max = 2000) String conditionsText,
            @NotBlank @Size(max = 300) String actionPattern,
            Boolean requiresApproval,
            @Size(max = 120) String scheduleExpr,
            @Size(max = 64) String timezone,
            @Min(0) @Max(5) Integer retries
    ) {}

    public record UpdateAutomationRequest(
            @Size(max = 200) String name,
            @Size(max = 100) String triggerEvent,
            @Size(max = 2000) String conditionsText,
            @Size(max = 300) String actionPattern,
            Boolean requiresApproval,
            @Size(max = 120) String scheduleExpr,
            @Size(max = 64) String timezone,
            @Min(0) @Max(5) Integer retries,
            Boolean paused
    ) {}

    public record RunAutomationRequest(
            @Size(max = 128) String idempotencyKey,
            Map<String, Object> payload,
            Boolean simulateTransientFailure
    ) {}

    public record ApprovalDecisionRequest(
            @Size(max = 500) String comment
    ) {}
}
