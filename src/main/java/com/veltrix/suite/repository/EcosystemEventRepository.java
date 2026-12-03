package com.veltrix.suite.repository;

import com.veltrix.suite.model.EcosystemEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EcosystemEventRepository extends JpaRepository<EcosystemEvent, String> {
    List<EcosystemEvent> findTop100ByOrganizationIdOrderByCreatedAtDesc(String organizationId);
    List<EcosystemEvent> findByOrganizationIdAndStatusOrderByCreatedAtDesc(String organizationId, String status);
    Optional<EcosystemEvent> findByOrganizationIdAndEventIdAndChannel(String organizationId, String eventId, String channel);
    Optional<EcosystemEvent> findByIdAndOrganizationId(String id, String organizationId);
}
