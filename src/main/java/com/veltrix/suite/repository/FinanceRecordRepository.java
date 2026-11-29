package com.veltrix.suite.repository;

import com.veltrix.suite.model.FinanceRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FinanceRecordRepository extends JpaRepository<FinanceRecord, String> {
    List<FinanceRecord> findByOrganizationId(String organizationId);
    List<FinanceRecord> findByOrganizationIdAndType(String organizationId, String type);
}
