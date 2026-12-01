package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "actividades_crm")
public class CrmActivity {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false, length = 64)
    private String organizationId;

    @Column(name = "lead_id", length = 64)
    private String leadId;

    @Column(name = "contact_id", length = 64)
    private String contactId;

    @Column(name = "opportunity_id", length = 64)
    private String opportunityId;

    @Column(nullable = false, length = 50)
    private String channel = "note";

    @Column(nullable = false, length = 1000)
    private String summary;

    @Column(name = "actor_id", nullable = false, length = 64)
    private String actorId;

    @Column(name = "actor_email", nullable = false, length = 150)
    private String actorEmail;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt = LocalDateTime.now();

    public CrmActivity() {}

    public CrmActivity(String id, String organizationId, String leadId, String contactId, String opportunityId, String channel, String summary, String actorId, String actorEmail) {
        this.id = id;
        this.organizationId = organizationId;
        this.leadId = leadId;
        this.contactId = contactId;
        this.opportunityId = opportunityId;
        this.channel = channel != null ? channel : "note";
        this.summary = summary;
        this.actorId = actorId;
        this.actorEmail = actorEmail;
        this.occurredAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getLeadId() { return leadId; }
    public void setLeadId(String leadId) { this.leadId = leadId; }
    public String getContactId() { return contactId; }
    public void setContactId(String contactId) { this.contactId = contactId; }
    public String getOpportunityId() { return opportunityId; }
    public void setOpportunityId(String opportunityId) { this.opportunityId = opportunityId; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }
    public String getActorEmail() { return actorEmail; }
    public void setActorEmail(String actorEmail) { this.actorEmail = actorEmail; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(LocalDateTime occurredAt) { this.occurredAt = occurredAt; }
}
