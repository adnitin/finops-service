package com.finops.ingestion.dto;

import com.finops.ingestion.entity.BatchStatus;
import com.finops.ingestion.entity.IngestionBatch;

import java.time.Instant;
import java.util.UUID;

/**
 * Response payload describing the current execution status and row counts of an ingested CSV batch.
 */
public record BatchStatusResponse(
        UUID batchUuid,
        String fileName,
        String fileSha256,
        BatchStatus status,
        int totalRows,
        int reconciledRows,
        int quarantinedRows,
        Instant createdAt
) {
    public static BatchStatusResponse from(IngestionBatch batch) {
        return new BatchStatusResponse(
                batch.getBatchUuid(),
                batch.getFileName(),
                batch.getFileSha256(),
                batch.getStatus(),
                batch.getTotalRows(),
                batch.getReconciledRows(),
                batch.getQuarantinedRows(),
                batch.getCreatedAt()
        );
    }
}
