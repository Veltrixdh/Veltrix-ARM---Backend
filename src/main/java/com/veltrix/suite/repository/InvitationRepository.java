package com.veltrix.suite.repository;

import com.veltrix.suite.model.Invitation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InvitationRepository extends JpaRepository<Invitation, String> {
    Optional<Invitation> findByTokenHash(String tokenHash);
    List<Invitation> findByOrganizationIdAndAceptadaEnIsNullAndRevocadaEnIsNull(String organizationId);
    Optional<Invitation> findByOrganizationIdAndEmailIgnoreCaseAndAceptadaEnIsNullAndRevocadaEnIsNull(String organizationId, String email);
    Optional<Invitation> findByIdAndOrganizationId(String id, String organizationId);
}
