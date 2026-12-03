package com.veltrix.suite.repository;

import com.veltrix.suite.model.Meeting;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MeetingRepository extends JpaRepository<Meeting, String> {
    List<Meeting> findByOrganizationId(String organizationId);
    Optional<Meeting> findByIdAndOrganizationId(String id, String organizationId);
    Optional<Meeting> findByOrganizationIdAndExternalEventId(String organizationId, String externalEventId);
}
