package com.veltrix.suite.repository;

import com.veltrix.suite.model.KnowledgeDocumentVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface KnowledgeDocumentVersionRepository extends JpaRepository<KnowledgeDocumentVersion, String> {
    List<KnowledgeDocumentVersion> findByOrganizationIdAndDocumentIdOrderByVersionNumberDesc(String organizationId, String documentId);
}
