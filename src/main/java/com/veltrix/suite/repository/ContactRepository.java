package com.veltrix.suite.repository;

import com.veltrix.suite.model.Contact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ContactRepository extends JpaRepository<Contact, String> {
    List<Contact> findByOrganizationIdAndMergedIntoIdIsNull(String organizationId);
    Optional<Contact> findByOrganizationIdAndEmailIgnoreCaseAndMergedIntoIdIsNull(String organizationId, String email);
}
