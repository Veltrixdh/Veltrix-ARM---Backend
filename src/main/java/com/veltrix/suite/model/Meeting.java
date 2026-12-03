package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "reuniones")
public class Meeting {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(nullable = false)
    private String title;

    @Column(name = "starts_at", nullable = false)
    private LocalDateTime startsAt = LocalDateTime.now();

    @Column(length = 1000)
    private String participants;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(columnDefinition = "TEXT")
    private String decisions;

    @Column(nullable = false)
    private int version = 1;

    @Column(name = "recording_consent", nullable = false)
    private boolean recordingConsent = false;

    @Column(name = "external_event_id", length = 128)
    private String externalEventId;

    @Column(name = "updated_by", length = 150)
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Meeting() {}

    public Meeting(String id, String organizationId, String title, LocalDateTime startsAt, String participants, String notes, String decisions) {
        this.id = id;
        this.organizationId = organizationId;
        this.title = title;
        this.startsAt = startsAt != null ? startsAt : LocalDateTime.now();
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
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
    public boolean isRecordingConsent() { return recordingConsent; }
    public void setRecordingConsent(boolean recordingConsent) { this.recordingConsent = recordingConsent; }
    public String getExternalEventId() { return externalEventId; }
    public void setExternalEventId(String externalEventId) { this.externalEventId = externalEventId; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
