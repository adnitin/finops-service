package com.finops.reconciliation.dto;

import com.finops.reconciliation.entity.ReconciliationDiscrepancy;

import java.time.Instant;
import java.util.UUID;

/**
 * API response DTO representing a quarantined {@link ReconciliationDiscrepancy} record
 * and its resolution audit details.
 */
public record DiscrepancyResponse(
        Long id,
        UUID batchUuid,
        int rowNumber,
        String rawCsvLine,
        String errorCode,
        String errorReason,
        boolean resolved,
        String resolvedByUsername,
        Instant resolvedAt,
        String resolutionNote,
        Instant createdAt
) {

    public static DiscrepancyResponse from(ReconciliationDiscrepancy discrepancy) {
        return new DiscrepancyResponse(
                discrepancy.getId(),
                discrepancy.getBatch() != null ? discrepancy.getBatch().getBatchUuid() : null,
                discrepancy.getRowNumber() != null ? discrepancy.getRowNumber() : 0,
                discrepancy.getRawCsvLine(),
                discrepancy.getErrorCode(),
                discrepancy.getErrorReason(),
                discrepancy.isResolved(),
                discrepancy.getResolvedByUser() != null ? discrepancy.getResolvedByUser().getUsername() : null,
                discrepancy.getResolvedAt(),
                discrepancy.getResolutionNote(),
                discrepancy.getCreatedAt()
        );
    }
}
