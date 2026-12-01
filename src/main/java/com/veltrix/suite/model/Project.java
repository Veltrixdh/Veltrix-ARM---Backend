package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "proyectos")
public class Project {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(nullable = false)
    private String name;

    @Column(name = "client_name", nullable = false)
    private String clientName;

    private String responsible;

    @Column(name = "responsible_user_id", length = 64)
    private String responsibleUserId;

    private int progress = 0;

    @Column(nullable = false)
    private String status = "active"; // planning, active, review, completed, blocked

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(nullable = false)
    private long version = 0L;

    @Column(name = "opportunity_id", length = 64)
    private String opportunityId;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Project() {}

    public Project(String id, String organizationId, String name, String clientName, String responsible, int progress, String status, LocalDate dueDate) {
        this.id = id;
        this.organizationId = organizationId;
        this.name = name;
        this.clientName = clientName;
        this.responsible = responsible;
        this.progress = progress;
        this.status = status;
        this.dueDate = dueDate;
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }
    public String getResponsible() { return responsible; }
    public void setResponsible(String responsible) { this.responsible = responsible; }
    public String getResponsibleUserId() { return responsibleUserId; }
    public void setResponsibleUserId(String responsibleUserId) { this.responsibleUserId = responsibleUserId; }
    public int getProgress() { return progress; }
    public void setProgress(int progress) { this.progress = progress; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public String getOpportunityId() { return opportunityId; }
    public void setOpportunityId(String opportunityId) { this.opportunityId = opportunityId; }
    public LocalDateTime getClosedAt() { return closedAt; }
    public void setClosedAt(LocalDateTime closedAt) { this.closedAt = closedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
