package com.finops.ledger.dto;

import com.finops.ledger.entity.InvoiceStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Read-only DTO representing an AR invoice header together with its SKU line items and payment entries.
 */
public record InvoiceLedgerResponse(
        Long id,
        String invoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        BigDecimal totalAmount,
        BigDecimal paidAmount,
        BigDecimal remainingBalance,
        InvoiceStatus status,
        List<InvoiceLineItemResponse> lineItems,
        List<PaymentLedgerEntryResponse> payments
) {
}
