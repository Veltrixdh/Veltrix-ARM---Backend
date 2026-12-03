package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "versiones_documento")
public class KnowledgeDocumentVersion {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false)
    private String organizationId;

    @Column(name = "document_id", nullable = false)
    private String documentId;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String content;

    private String tags;

    @Column(name = "edited_by", nullable = false)
    private String editedBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public KnowledgeDocumentVersion() {}

    public KnowledgeDocumentVersion(String id, String organizationId, String documentId, int versionNumber,
                                    String title, String content, String tags, String editedBy) {
        this.id = id;
        this.organizationId = organizationId;
        this.documentId = documentId;
        this.versionNumber = versionNumber;
        this.title = title;
        this.content = content;
        this.tags = tags;
        this.editedBy = editedBy;
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getDocumentId() { return documentId; }
    public void setDocumentId(String documentId) { this.documentId = documentId; }
    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getTags() { return tags; }
    public void setTags(String tags) { this.tags = tags; }
    public String getEditedBy() { return editedBy; }
    public void setEditedBy(String editedBy) { this.editedBy = editedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
