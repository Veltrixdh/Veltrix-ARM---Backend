package com.veltrix.suite.repository;

import com.veltrix.suite.model.Lead;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface LeadRepository extends JpaRepository<Lead, String> {
    List<Lead> findByOrganizationId(String organizationId);
    List<Lead> findByOrganizationIdAndStage(String organizationId, String stage);
}
