package com.veltrix.suite.repository;

import com.veltrix.suite.model.ApprovalRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, String> {
    List<ApprovalRequest> findByOrganizationIdOrderByRequestedAtDesc(String organizationId);
    List<ApprovalRequest> findByOrganizationIdAndStatusOrderByRequestedAtDesc(String organizationId, String status);
    Optional<ApprovalRequest> findByIdAndOrganizationId(String id, String organizationId);
}
