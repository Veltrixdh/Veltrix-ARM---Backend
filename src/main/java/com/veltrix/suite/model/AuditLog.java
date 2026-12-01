package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "auditoria")
public class AuditLog {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false, length = 64)
    private String organizationId;

    @Column(name = "actor_id", length = 64)
    private String actorId;

    @Column(name = "actor_email", nullable = false, length = 150)
    private String actorEmail;

    @Column(nullable = false, length = 100)
    private String action;

    @Column(nullable = false, length = 64)
    private String resource = "security";

    @Column(name = "target_id", length = 64)
    private String targetId;

    @Column(nullable = false, length = 32)
    private String outcome = "success";

    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Column(columnDefinition = "TEXT")
    private String details;

    @Column(nullable = false)
    private LocalDateTime timestamp = LocalDateTime.now();

    public AuditLog() {}

    public AuditLog(String id, String organizationId, String actorEmail, String action, String details) {
        this(id, organizationId, actorEmail, actorEmail, action, "security", null, "success", null, details);
    }

    public AuditLog(String id, String organizationId, String actorId, String actorEmail, String action,
                    String resource, String targetId, String outcome, String correlationId, String details) {
        this.id = id;
        this.organizationId = organizationId;
        this.actorId = actorId;
        this.actorEmail = actorEmail;
        this.action = action;
        this.resource = resource != null ? resource : "security";
        this.targetId = targetId;
        this.outcome = outcome != null ? outcome : "success";
        this.correlationId = correlationId;
        this.details = details;
        this.timestamp = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }
    public String getActorEmail() { return actorEmail; }
    public void setActorEmail(String actorEmail) { this.actorEmail = actorEmail; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getResource() { return resource; }
    public void setResource(String resource) { this.resource = resource; }
    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String outcome) { this.outcome = outcome; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }
    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public void setTimestamp(LocalDateTime timestamp) { this.timestamp = timestamp; }
}
