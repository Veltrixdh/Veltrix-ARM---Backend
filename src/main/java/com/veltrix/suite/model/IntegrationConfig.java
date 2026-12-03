package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "integraciones")
public class IntegrationConfig {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(nullable = false)
    private String kind;

    @Column(nullable = false)
    private String name;

    private String endpoint;

    @Column(name = "account_label")
    private String accountLabel;

    @Column(name = "secret_encrypted", length = 512)
    private String secretEncrypted;

    @Column(name = "secret_configured", nullable = false)
    private boolean secretConfigured = false;

    @Column(nullable = false)
    private String status = "pending_configuration";

    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "last_error_redacted", length = 500)
    private String lastErrorRedacted;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public IntegrationConfig() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getAccountLabel() { return accountLabel; }
    public void setAccountLabel(String accountLabel) { this.accountLabel = accountLabel; }
    public String getSecretEncrypted() { return secretEncrypted; }
    public void setSecretEncrypted(String secretEncrypted) { this.secretEncrypted = secretEncrypted; }
    public boolean isSecretConfigured() { return secretConfigured; }
    public void setSecretConfigured(boolean secretConfigured) { this.secretConfigured = secretConfigured; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(LocalDateTime lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }
    public String getLastErrorRedacted() { return lastErrorRedacted; }
    public void setLastErrorRedacted(String lastErrorRedacted) { this.lastErrorRedacted = lastErrorRedacted; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
