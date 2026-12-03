package com.veltrix.suite.repository;

import com.veltrix.suite.model.AutomationRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AutomationRuleRepository extends JpaRepository<AutomationRule, String> {
    List<AutomationRule> findByOrganizationIdAndDeletedFalseOrderByCreatedAtDesc(String organizationId);
    Optional<AutomationRule> findByIdAndOrganizationIdAndDeletedFalse(String id, String organizationId);
    List<AutomationRule> findByOrganizationIdAndTriggerEventAndPausedFalseAndDeletedFalse(String organizationId, String triggerEvent);
}
