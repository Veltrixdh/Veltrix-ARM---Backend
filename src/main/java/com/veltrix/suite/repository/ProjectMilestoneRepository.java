package com.veltrix.suite.repository;

import com.veltrix.suite.model.ProjectMilestone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ProjectMilestoneRepository extends JpaRepository<ProjectMilestone, String> {
    List<ProjectMilestone> findByOrganizationIdAndProjectId(String organizationId, String projectId);
}
