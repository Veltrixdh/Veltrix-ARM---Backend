package com.veltrix.suite.model;

import jakarta.persistence.*;

@Entity
@Table(name = "agentes")
public class AgentEntity {

    @Id
    private String id;

    @Column(name = "organizacion_id")
    private String organizationId = "org_veltrix_corp";

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String area;

    private String objective;

    @Column(nullable = false)
    private String autonomy = "supervised"; // "supervised", "approval_required", "automatic"

    @Column(nullable = false)
    private String status = "active"; // "active", "paused", "review"

    @Column(name = "success_rate")
    private double successRate = 98.5;

    private int executions = 0;

    @Column(name = "error_count")
    private int errorCount = 0;

    public AgentEntity() {}

    public AgentEntity(String id, String organizationId, String name, String area, String objective, String autonomy, String status, double successRate, int executions) {
        this.id = id;
        this.organizationId = organizationId;
        this.name = name;
        this.area = area;
        this.objective = objective;
        this.autonomy = autonomy;
        this.status = status;
        this.successRate = successRate;
        this.executions = executions;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getArea() { return area; }
    public void setArea(String area) { this.area = area; }

    public String getObjective() { return objective; }
    public void setObjective(String objective) { this.objective = objective; }

    public String getAutonomy() { return autonomy; }
    public void setAutonomy(String autonomy) { this.autonomy = autonomy; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public double getSuccessRate() { return successRate; }
    public void setSuccessRate(double successRate) { this.successRate = successRate; }

    public int getExecutions() { return executions; }
    public void setExecutions(int executions) { this.executions = executions; }

    public int getErrorCount() { return errorCount; }
    public void setErrorCount(int errorCount) { this.errorCount = errorCount; }
}
