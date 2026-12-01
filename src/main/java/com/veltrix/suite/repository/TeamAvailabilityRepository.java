package com.veltrix.suite.repository;

import com.veltrix.suite.model.TeamAvailability;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TeamAvailabilityRepository extends JpaRepository<TeamAvailability, String> {
    List<TeamAvailability> findByOrganizationId(String organizationId);
    Optional<TeamAvailability> findByOrganizationIdAndUserId(String organizationId, String userId);
}
