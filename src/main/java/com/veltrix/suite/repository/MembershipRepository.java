package com.veltrix.suite.repository;

import com.veltrix.suite.model.Membership;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MembershipRepository extends JpaRepository<Membership, String> {
    Optional<Membership> findByUserIdAndOrganizationIdAndActivoTrue(String userId, String organizationId);
    Optional<Membership> findByUserIdAndOrganizationId(String userId, String organizationId);
    List<Membership> findByOrganizationIdAndActivoTrue(String organizationId);
    List<Membership> findByUserIdAndActivoTrue(String userId);
    long countByOrganizationIdAndRolIgnoreCaseAndActivoTrue(String organizationId, String rol);
    long countByOrganizationIdAndActivoTrue(String organizationId);
}
