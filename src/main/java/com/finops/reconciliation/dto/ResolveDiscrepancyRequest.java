package com.finops.reconciliation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload submitted by a finance analyst to mark a quarantined discrepancy as resolved.
 */
public record ResolveDiscrepancyRequest(
        @NotBlank(message = "Resolution note must not be blank.")
        @Size(max = 2000, message = "Resolution note must not exceed 2000 characters.")
        String resolutionNote
) {
}
