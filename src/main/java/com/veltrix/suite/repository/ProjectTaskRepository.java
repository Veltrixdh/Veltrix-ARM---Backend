package com.veltrix.suite.repository;

import com.veltrix.suite.model.ProjectTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ProjectTaskRepository extends JpaRepository<ProjectTask, String> {
    List<ProjectTask> findByOrganizationId(String organizationId);
    List<ProjectTask> findByOrganizationIdAndProjectId(String organizationId, String projectId);
    List<ProjectTask> findByOrganizationIdAndAssigneeUserId(String organizationId, String assigneeUserId);
}
