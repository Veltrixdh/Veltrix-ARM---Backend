package com.veltrix.suite.repository;

import com.veltrix.suite.model.CrmActivity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CrmActivityRepository extends JpaRepository<CrmActivity, String> {
    List<CrmActivity> findByOrganizationIdOrderByOccurredAtDesc(String organizationId);
    List<CrmActivity> findByOrganizationIdAndLeadIdOrderByOccurredAtDesc(String organizationId, String leadId);
    List<CrmActivity> findByOrganizationIdAndContactIdOrderByOccurredAtDesc(String organizationId, String contactId);
    List<CrmActivity> findByOrganizationIdAndOpportunityIdOrderByOccurredAtDesc(String organizationId, String opportunityId);
}
