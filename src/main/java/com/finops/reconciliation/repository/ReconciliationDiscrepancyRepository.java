package com.finops.reconciliation.repository;

import com.finops.reconciliation.entity.ReconciliationDiscrepancy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Spring Data JPA repository for {@link ReconciliationDiscrepancy} entities.
 */
public interface ReconciliationDiscrepancyRepository extends JpaRepository<ReconciliationDiscrepancy, Long> {

    Page<ReconciliationDiscrepancy> findByBatchBatchUuid(UUID batchUuid, Pageable pageable);

    Page<ReconciliationDiscrepancy> findByResolved(boolean resolved, Pageable pageable);

    Page<ReconciliationDiscrepancy> findByBatchBatchUuidAndResolved(UUID batchUuid, boolean resolved, Pageable pageable);
}
