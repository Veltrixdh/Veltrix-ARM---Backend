package com.veltrix.suite.repository;

import com.veltrix.suite.model.AutomationRun;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AutomationRunRepository extends JpaRepository<AutomationRun, String> {
    List<AutomationRun> findTop100ByOrganizationIdOrderByStartedAtDesc(String organizationId);
    Optional<AutomationRun> findByOrganizationIdAndAutomationIdAndIdempotencyKey(
            String organizationId, String automationId, String idempotencyKey);
    Optional<AutomationRun> findByIdAndOrganizationId(String id, String organizationId);
}
