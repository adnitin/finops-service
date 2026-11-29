package com.finops.ingestion.dto;

import com.finops.ingestion.entity.BatchStatus;
import com.finops.ingestion.entity.IngestionBatch;

import java.time.Instant;
import java.util.UUID;

/**
 * Response payload returned with HTTP 202 Accepted when a CSV batch is staged for asynchronous processing.
 */
public record BatchUploadResponse(
        UUID batchUuid,
        String fileName,
        String fileSha256,
        BatchStatus status,
        Instant createdAt,
        String message
) {
    public static BatchUploadResponse from(IngestionBatch batch) {
        return new BatchUploadResponse(
                batch.getBatchUuid(),
                batch.getFileName(),
                batch.getFileSha256(),
                batch.getStatus(),
                batch.getCreatedAt(),
                "CSV batch accepted for asynchronous reconciliation processing."
        );
    }
}
