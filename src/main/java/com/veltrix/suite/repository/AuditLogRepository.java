package com.veltrix.suite.repository;

import com.veltrix.suite.model.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, String> {
    List<AuditLog> findByOrganizationIdOrderByTimestampDesc(String organizationId);
}
