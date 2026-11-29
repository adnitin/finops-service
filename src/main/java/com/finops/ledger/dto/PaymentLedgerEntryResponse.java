package com.finops.ledger.dto;

import com.finops.ledger.entity.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Read-only DTO representing an immutable payment settlement ledger entry applied to an invoice.
 */
public record PaymentLedgerEntryResponse(
        Long id,
        String transactionRef,
        UUID batchUuid,
        BigDecimal amountPaid,
        PaymentMethod paymentMethod,
        Instant settledAt
) {
}
