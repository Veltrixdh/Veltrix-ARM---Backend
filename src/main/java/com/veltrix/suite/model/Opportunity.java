package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "oportunidades")
public class Opportunity {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(nullable = false)
    private String name;

    @Column(name = "client_name")
    private String clientName;

    @Column(name = "\"value\"", precision = 15, scale = 2)
    private BigDecimal value;

    @Column(nullable = false)
    private String stage = "discovery";

    private int probability = 50;

    @Column(name = "expected_close_date")
    private LocalDate expectedCloseDate;

    @Column(nullable = false)
    private long version = 0L;

    @Column(name = "lead_id", length = 64)
    private String leadId;

    @Column(name = "loss_reason", length = 500)
    private String lossReason;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(nullable = false)
    private boolean archived = false;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Opportunity() {}

    public Opportunity(String id, String organizationId, String name, String clientName, BigDecimal value, String stage, int probability, LocalDate expectedCloseDate) {
        this.id = id;
        this.organizationId = organizationId;
        this.name = name;
        this.clientName = clientName;
        this.value = value;
        this.stage = stage;
        this.probability = probability;
        this.expectedCloseDate = expectedCloseDate;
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
    public BigDecimal getValue() { return value; }
    public void setValue(BigDecimal value) { this.value = value; }
    public String getStage() { return stage; }
    public void setStage(String stage) { this.stage = stage; }
    public int getProbability() { return probability; }
    public void setProbability(int probability) { this.probability = probability; }
    public LocalDate getExpectedCloseDate() { return expectedCloseDate; }
    public void setExpectedCloseDate(LocalDate expectedCloseDate) { this.expectedCloseDate = expectedCloseDate; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public String getLeadId() { return leadId; }
    public void setLeadId(String leadId) { this.leadId = leadId; }
    public String getLossReason() { return lossReason; }
    public void setLossReason(String lossReason) { this.lossReason = lossReason; }
    public LocalDateTime getClosedAt() { return closedAt; }
    public void setClosedAt(LocalDateTime closedAt) { this.closedAt = closedAt; }
    public boolean isArchived() { return archived; }
    public void setArchived(boolean archived) { this.archived = archived; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
