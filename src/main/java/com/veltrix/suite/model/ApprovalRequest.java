package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "aprobaciones")
public class ApprovalRequest {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(name = "automation_id", nullable = false)
    private String automationId;

    @Column(name = "run_id")
    private String runId;

    @Column(nullable = false)
    private String action;

    @Column(name = "payload_redacted", columnDefinition = "TEXT")
    private String payloadRedacted;

    @Column(nullable = false)
    private String status = "pending";

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt = LocalDateTime.now();

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Version
    @Column(nullable = false)
    private long version = 0L;

    public ApprovalRequest() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getAutomationId() { return automationId; }
    public void setAutomationId(String automationId) { this.automationId = automationId; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getPayloadRedacted() { return payloadRedacted; }
    public void setPayloadRedacted(String payloadRedacted) { this.payloadRedacted = payloadRedacted; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getRequestedAt() { return requestedAt; }
    public void setRequestedAt(LocalDateTime requestedAt) { this.requestedAt = requestedAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }
    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime decidedAt) { this.decidedAt = decidedAt; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
}
