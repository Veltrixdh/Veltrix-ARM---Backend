package com.veltrix.suite.dto;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

public final class ProjectDtos {
    private ProjectDtos() {}

    public record ProjectCreateRequest(
            @NotBlank(message = "El nombre del proyecto es obligatorio.") String name,
            @NotBlank(message = "El nombre del cliente es obligatorio.") String clientName,
            String responsible,
            String responsibleUserId,
            @Min(0) @Max(100) Integer progress,
            String status,
            LocalDate dueDate
    ) {}

    public record ProjectUpdateRequest(
            String name,
            String clientName,
            String responsible,
            String responsibleUserId,
            @Min(0) @Max(100) Integer progress,
            String status,
            LocalDate dueDate
    ) {}

    public record ProjectResponse(
            String id,
            String organizationId,
            String name,
            String clientName,
            String responsible,
            String responsibleUserId,
            int progress,
            String status,
            LocalDate dueDate,
            String opportunityId,
            String closedAt,
            long taskCount,
            long overdueTaskCount,
            String createdAt
    ) {}

    public record TaskCreateRequest(
            @NotBlank(message = "El título de la tarea es obligatorio.") String title,
            String assigneeUserId,
            String status,
            String priority,
            LocalDate dueDate,
            @Min(1) @Max(500) Integer estimatedHours,
            String dependsOnTaskId
    ) {}

    public record TaskUpdateRequest(
            String title,
            String assigneeUserId,
            String status,
            String priority,
            LocalDate dueDate,
            @Min(1) @Max(500) Integer estimatedHours,
            String dependsOnTaskId
    ) {}

    public record TaskResponse(
            String id,
            String projectId,
            String title,
            String assigneeUserId,
            String status,
            String priority,
            LocalDate dueDate,
            int estimatedHours,
            String dependsOnTaskId,
            boolean overdue,
            String capacityWarning,
            String createdAt
    ) {}

    public record MilestoneCreateRequest(
            @NotBlank(message = "El título del hito es obligatorio.") String title,
            LocalDate dueDate
    ) {}

    public record MilestoneCompleteRequest(
            @NotBlank(message = "La evidencia de cierre del hito es obligatoria.") String evidence
    ) {}

    public record MilestoneResponse(
            String id,
            String projectId,
            String title,
            LocalDate dueDate,
            String completedAt,
            String evidence,
            String createdAt
    ) {}

    public record AvailabilityUpsertRequest(
            @Min(0) @Max(168) Integer weeklyCapacityHours,
            String status,
            LocalDate absenceStart,
            LocalDate absenceEnd
    ) {}

    public record TeamMemberWorkloadResponse(
            String id,
            String name,
            String email,
            String role,
            int activeTasks,
            int assignedHours,
            Integer weeklyCapacityHours,
            Integer availability,
            String availabilityLabel,
            boolean overloaded,
            String status,
            LocalDate absenceStart,
            LocalDate absenceEnd
    ) {}
}
