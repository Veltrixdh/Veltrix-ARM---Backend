package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "reuniones")
public class Meeting {

    @Id
    private String id;

    @Column(name = "organizacion_id")
    private String organizationId = "org_veltrix_corp";

    @Column(nullable = false)
    private String title;

    @Column(name = "starts_at")
    private LocalDateTime startsAt = LocalDateTime.now();

    @Column(length = 1000)
    private String participants;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(columnDefinition = "TEXT")
    private String decisions;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    public Meeting() {}

    public Meeting(String id, String organizationId, String title, LocalDateTime startsAt, String participants, String notes, String decisions) {
        this.id = id;
        this.organizationId = organizationId;
        this.title = title;
        this.startsAt = startsAt;
        this.participants = participants;
        this.notes = notes;
        this.decisions = decisions;
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public LocalDateTime getStartsAt() { return startsAt; }
    public void setStartsAt(LocalDateTime startsAt) { this.startsAt = startsAt; }

    public String getParticipants() { return participants; }
    public void setParticipants(String participants) { this.participants = participants; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getDecisions() { return decisions; }
    public void setDecisions(String decisions) { this.decisions = decisions; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
