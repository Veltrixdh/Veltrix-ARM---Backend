package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "compromisos_reunion")
public class MeetingCommitment {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(name = "meeting_id", nullable = false)
    private String meetingId;

    @Column(nullable = false)
    private String title;

    @Column(name = "source_quote", length = 1000)
    private String sourceQuote;

    @Column(name = "assignee_user_id")
    private String assigneeUserId;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(nullable = false)
    private String status = "pending";

    @Column(name = "created_task_id")
    private String createdTaskId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public MeetingCommitment() {}

    public MeetingCommitment(String id, String organizationId, String meetingId, String title,
                             String sourceQuote, String assigneeUserId, LocalDate dueDate) {
        this.id = id;
        this.organizationId = organizationId;
        this.meetingId = meetingId;
        this.title = title;
        this.sourceQuote = sourceQuote;
        this.assigneeUserId = assigneeUserId;
        this.dueDate = dueDate;
        this.status = "pending";
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getMeetingId() { return meetingId; }
    public void setMeetingId(String meetingId) { this.meetingId = meetingId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSourceQuote() { return sourceQuote; }
    public void setSourceQuote(String sourceQuote) { this.sourceQuote = sourceQuote; }
    public String getAssigneeUserId() { return assigneeUserId; }
    public void setAssigneeUserId(String assigneeUserId) { this.assigneeUserId = assigneeUserId; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCreatedTaskId() { return createdTaskId; }
    public void setCreatedTaskId(String createdTaskId) { this.createdTaskId = createdTaskId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
