package com.finops.ledger.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Read-only DTO representing a master B2B client account's consolidated AR ledger and invoice breakdown.
 */
public record ClientLedgerResponse(
        String clientCode,
        String companyName,
        String billingEmail,
        BigDecimal creditLimit,
        BigDecimal totalInvoicedAmount,
        BigDecimal totalPaidAmount,
        BigDecimal outstandingBalance,
        int invoiceCount,
        Instant updatedAt,
        List<InvoiceLedgerResponse> invoices
) {
}
