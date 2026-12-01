package com.veltrix.suite.repository;

import com.veltrix.suite.model.VerificationToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface VerificationTokenRepository extends JpaRepository<VerificationToken, String> {
    Optional<VerificationToken> findByTokenHashAndTipo(String tokenHash, String tipo);
    List<VerificationToken> findByUserIdAndTipoAndUsadoEnIsNull(String userId, String tipo);
}
