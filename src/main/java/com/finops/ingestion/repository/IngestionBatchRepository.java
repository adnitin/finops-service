package com.finops.ingestion.repository;

import com.finops.ingestion.entity.IngestionBatch;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link IngestionBatch} entities.
 */
public interface IngestionBatchRepository extends JpaRepository<IngestionBatch, Long> {

    Optional<IngestionBatch> findByFileSha256(String fileSha256);

    Optional<IngestionBatch> findByBatchUuid(UUID batchUuid);
}
