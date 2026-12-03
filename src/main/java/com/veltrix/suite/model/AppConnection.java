package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "conexiones_apps")
public class AppConnection {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(name = "product_key", nullable = false)
    private String productKey;

    @Column(name = "product_version", nullable = false)
    private String productVersion = "1.0.0";

    @Column(nullable = false, length = 500)
    private String scopes = "events:read";

    @Column(nullable = false)
    private String status = "active";

    @Column(name = "secret_hash", nullable = false, length = 128)
    private String secretHash;

    @Column(name = "previous_secret_hash", length = 128)
    private String previousSecretHash;

    @Column(name = "standalone_mode", nullable = false)
    private boolean standaloneMode = false;

    @Column(name = "last_success_at")
    private LocalDateTime lastSuccessAt;

    @Column(name = "last_error_redacted", length = 500)
    private String lastErrorRedacted;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public AppConnection() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getProductKey() { return productKey; }
    public void setProductKey(String productKey) { this.productKey = productKey; }
    public String getProductVersion() { return productVersion; }
    public void setProductVersion(String productVersion) { this.productVersion = productVersion; }
    public String getScopes() { return scopes; }
    public void setScopes(String scopes) { this.scopes = scopes; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSecretHash() { return secretHash; }
    public void setSecretHash(String secretHash) { this.secretHash = secretHash; }
    public String getPreviousSecretHash() { return previousSecretHash; }
    public void setPreviousSecretHash(String previousSecretHash) { this.previousSecretHash = previousSecretHash; }
    public boolean isStandaloneMode() { return standaloneMode; }
    public void setStandaloneMode(boolean standaloneMode) { this.standaloneMode = standaloneMode; }
    public LocalDateTime getLastSuccessAt() { return lastSuccessAt; }
    public void setLastSuccessAt(LocalDateTime lastSuccessAt) { this.lastSuccessAt = lastSuccessAt; }
    public String getLastErrorRedacted() { return lastErrorRedacted; }
    public void setLastErrorRedacted(String lastErrorRedacted) { this.lastErrorRedacted = lastErrorRedacted; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
