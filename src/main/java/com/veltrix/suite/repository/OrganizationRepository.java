package com.veltrix.suite.repository;

import com.veltrix.suite.model.Organization;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OrganizationRepository extends JpaRepository<Organization, String> {
    Optional<Organization> findByNombreIgnoreCase(String nombre);
}
