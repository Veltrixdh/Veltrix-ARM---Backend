package com.veltrix.suite.repository;

import com.veltrix.suite.model.AppConnection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AppConnectionRepository extends JpaRepository<AppConnection, String> {
    List<AppConnection> findByOrganizationIdOrderByCreatedAtDesc(String organizationId);
    Optional<AppConnection> findByOrganizationIdAndProductKey(String organizationId, String productKey);
    Optional<AppConnection> findByIdAndOrganizationId(String id, String organizationId);
}
