package com.veltrix.suite.repository;

import com.veltrix.suite.model.Budget;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BudgetRepository extends JpaRepository<Budget, String> {
    List<Budget> findByOrganizationId(String organizationId);
    List<Budget> findByOrganizationIdAndPeriod(String organizationId, String period);
    Optional<Budget> findByOrganizationIdAndCategoryIgnoreCaseAndPeriod(String organizationId, String category, String period);
}
