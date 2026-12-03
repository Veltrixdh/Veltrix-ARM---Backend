package com.veltrix.suite.repository;

import com.veltrix.suite.model.IntegrationConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IntegrationConfigRepository extends JpaRepository<IntegrationConfig, String> {
    List<IntegrationConfig> findByOrganizationIdOrderByCreatedAtDesc(String organizationId);
    Optional<IntegrationConfig> findByIdAndOrganizationId(String id, String organizationId);
    List<IntegrationConfig> findByOrganizationIdAndKindAndStatus(String organizationId, String kind, String status);
}
