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

    @Column(name = "organizacion_id")
    private String organizationId = "org_veltrix_corp";

    @Column(nullable = false)
    private String name;

    @Column(name = "client_name")
    private String clientName;

    @Column(precision = 15, scale = 2)
    private BigDecimal value;

    @Column(nullable = false)
    private String stage = "discovery"; // "discovery", "proposal", "negotiation", "won", "lost"

    private int probability = 50;

    @Column(name = "expected_close_date")
    private LocalDate expectedCloseDate;

    @Column(name = "created_at")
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

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
