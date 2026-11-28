package com.finops.ingestion.entity;

/**
 * Lifecycle statuses for an ingested CSV batch.
 * Matches the {@code chk_ingestion_batches_status} check constraint in V1 schema.
 */
public enum BatchStatus {
    PROCESSING,
    COMPLETED,
    COMPLETED_WITH_ERRORS,
    FAILED
}
