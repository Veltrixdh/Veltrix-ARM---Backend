package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "tareas_proyecto")
public class ProjectTask {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false, length = 64)
    private String organizationId;

    @Column(name = "project_id", nullable = false, length = 64)
    private String projectId;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(name = "assignee_user_id", length = 64)
    private String assigneeUserId;

    @Column(nullable = false, length = 32)
    private String status = "todo"; // todo, in_progress, review, done, blocked

    @Column(nullable = false, length = 32)
    private String priority = "medium"; // low, medium, high, urgent

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "estimated_hours", nullable = false)
    private int estimatedHours = 4;

    @Column(name = "depends_on_task_id", length = 64)
    private String dependsOnTaskId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public ProjectTask() {}

    public ProjectTask(String id, String organizationId, String projectId, String title, String assigneeUserId, String status, String priority, LocalDate dueDate, int estimatedHours, String dependsOnTaskId) {
        this.id = id;
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.title = title;
        this.assigneeUserId = assigneeUserId;
        this.status = status != null ? status : "todo";
        this.priority = priority != null ? priority : "medium";
        this.dueDate = dueDate;
        this.estimatedHours = estimatedHours > 0 ? estimatedHours : 4;
        this.dependsOnTaskId = dependsOnTaskId;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isOverdue() {
        return dueDate != null && dueDate.isBefore(LocalDate.now()) && !"done".equalsIgnoreCase(status);
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getProjectId() { return projectId; }
    public void setProjectId(String projectId) { this.projectId = projectId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getAssigneeUserId() { return assigneeUserId; }
    public void setAssigneeUserId(String assigneeUserId) { this.assigneeUserId = assigneeUserId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public int getEstimatedHours() { return estimatedHours; }
    public void setEstimatedHours(int estimatedHours) { this.estimatedHours = estimatedHours; }
    public String getDependsOnTaskId() { return dependsOnTaskId; }
    public void setDependsOnTaskId(String dependsOnTaskId) { this.dependsOnTaskId = dependsOnTaskId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
