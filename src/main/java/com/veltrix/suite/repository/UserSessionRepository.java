package com.veltrix.suite.repository;

import com.veltrix.suite.model.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserSessionRepository extends JpaRepository<UserSession, String> {
    Optional<UserSession> findByTokenId(String tokenId);
    List<UserSession> findByUserIdOrderByCreadoEnDesc(String userId);
    List<UserSession> findByUserIdAndRevocadoEnIsNull(String userId);
    List<UserSession> findByOrganizationIdAndRevocadoEnIsNull(String organizationId);
}
