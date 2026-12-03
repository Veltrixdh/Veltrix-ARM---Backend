package com.veltrix.suite.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public final class KnowledgeMeetingDtos {

    private KnowledgeMeetingDtos() {}

    public record CreateMeetingRequest(
            @NotBlank @Size(max = 255) String title,
            String startsAt,
            String participants,
            String notes,
            String decisions,
            Boolean recordingConsent,
            @Size(max = 128) String externalEventId
    ) {}

    public record UpdateMeetingRequest(
            @Size(max = 255) String title,
            String startsAt,
            String participants,
            String notes,
            String decisions,
            Boolean recordingConsent
    ) {}

    public record CreateCommitmentRequest(
            @NotBlank @Size(max = 300) String title,
            @Size(max = 1000) String sourceQuote,
            String assigneeUserId,
            LocalDate dueDate
    ) {}

    public record ConfirmCommitmentRequest(
            @NotBlank String projectId,
            String assigneeUserId,
            LocalDate dueDate
    ) {}

    public record CreateDocumentRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 100) String category,
            String content,
            String tags,
            @Size(max = 64) String source
    ) {}

    public record UpdateDocumentRequest(
            @Size(max = 255) String title,
            @Size(max = 100) String category,
            String content,
            String tags
    ) {}
}
