package com.veltrix.suite.repository;

import com.veltrix.suite.model.AgentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AgentRepository extends JpaRepository<AgentEntity, String> {
    List<AgentEntity> findByOrganizationId(String organizationId);
}
