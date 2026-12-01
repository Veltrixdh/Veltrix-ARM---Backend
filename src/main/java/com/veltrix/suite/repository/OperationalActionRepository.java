package com.veltrix.suite.repository;

import com.veltrix.suite.model.OperationalAction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OperationalActionRepository extends JpaRepository<OperationalAction, String> {
    List<OperationalAction> findByOrganizationIdOrderByCreatedAtDesc(String organizationId);
    Optional<OperationalAction> findByOrganizationIdAndIdempotencyKey(String organizationId, String idempotencyKey);
}
