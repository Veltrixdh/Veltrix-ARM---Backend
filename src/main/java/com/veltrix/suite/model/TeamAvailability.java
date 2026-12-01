package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "disponibilidad_equipo", uniqueConstraints = @UniqueConstraint(name = "uk_disp_org_user", columnNames = {"organizacion_id", "user_id"}))
public class TeamAvailability {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false, length = 64)
    private String organizationId;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "weekly_capacity_hours")
    private Integer weeklyCapacityHours;

    @Column(nullable = false, length = 32)
    private String status = "available"; // available, partial, ooo

    @Column(name = "absence_start")
    private LocalDate absenceStart;

    @Column(name = "absence_end")
    private LocalDate absenceEnd;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public TeamAvailability() {}

    public TeamAvailability(String id, String organizationId, String userId, Integer weeklyCapacityHours, String status, LocalDate absenceStart, LocalDate absenceEnd) {
        this.id = id;
        this.organizationId = organizationId;
        this.userId = userId;
        this.weeklyCapacityHours = weeklyCapacityHours;
        this.status = status != null ? status : "available";
        this.absenceStart = absenceStart;
        this.absenceEnd = absenceEnd;
        this.updatedAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public Integer getWeeklyCapacityHours() { return weeklyCapacityHours; }
    public void setWeeklyCapacityHours(Integer weeklyCapacityHours) { this.weeklyCapacityHours = weeklyCapacityHours; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDate getAbsenceStart() { return absenceStart; }
    public void setAbsenceStart(LocalDate absenceStart) { this.absenceStart = absenceStart; }
    public LocalDate getAbsenceEnd() { return absenceEnd; }
    public void setAbsenceEnd(LocalDate absenceEnd) { this.absenceEnd = absenceEnd; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
