package com.veltrix.suite.repository;

import com.veltrix.suite.model.WebhookEventRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WebhookEventRecordRepository extends JpaRepository<WebhookEventRecord, String> {
    List<WebhookEventRecord> findTop100ByOrganizationIdOrderByCreatedAtDesc(String organizationId);
    Optional<WebhookEventRecord> findByOrganizationIdAndEventIdAndDirection(String organizationId, String eventId, String direction);
    Optional<WebhookEventRecord> findByIdAndOrganizationId(String id, String organizationId);
}
