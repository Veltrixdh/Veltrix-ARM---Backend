package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "leads")
public class Lead {

    @Id
    private String id;

    @Column(name = "organizacion_id")
    private String organizationId = "org_veltrix_corp";

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String company;

    @Column(nullable = false)
    private String source;

    private String campaign;

    @Column(nullable = false)
    private String stage = "new"; // "new", "qualified", "contacted", "proposal", "won", "lost"

    private int score = 75;

    @Column(name = "next_action")
    private String nextAction;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    public Lead() {}

    public Lead(String id, String organizationId, String name, String email, String company, String source, String campaign) {
        this.id = id;
        this.organizationId = organizationId;
        this.name = name;
        this.email = email;
        this.company = company;
        this.source = source;
        this.campaign = campaign;
        this.stage = "new";
        this.score = 75;
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getCompany() { return company; }
    public void setCompany(String company) { this.company = company; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getCampaign() { return campaign; }
    public void setCampaign(String campaign) { this.campaign = campaign; }

    public String getStage() { return stage; }
    public void setStage(String stage) { this.stage = stage; }

    public int getScore() { return score; }
    public void setScore(int score) { this.score = score; }

    public String getNextAction() { return nextAction; }
    public void setNextAction(String nextAction) { this.nextAction = nextAction; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
