package com.veltrix.suite.repository;

import com.veltrix.suite.model.MeetingCommitment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MeetingCommitmentRepository extends JpaRepository<MeetingCommitment, String> {
    List<MeetingCommitment> findByOrganizationIdAndMeetingIdOrderByCreatedAtAsc(String organizationId, String meetingId);
    Optional<MeetingCommitment> findByIdAndOrganizationId(String id, String organizationId);
}
