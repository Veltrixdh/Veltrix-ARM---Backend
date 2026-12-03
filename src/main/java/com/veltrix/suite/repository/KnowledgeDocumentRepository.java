package com.veltrix.suite.repository;

import com.veltrix.suite.model.KnowledgeDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface KnowledgeDocumentRepository extends JpaRepository<KnowledgeDocument, String> {
    List<KnowledgeDocument> findByOrganizationId(String organizationId);
    Optional<KnowledgeDocument> findByIdAndOrganizationId(String id, String organizationId);
}
