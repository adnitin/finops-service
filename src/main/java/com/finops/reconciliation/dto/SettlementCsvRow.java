package com.finops.reconciliation.dto;

import com.finops.ledger.entity.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Immutable Java 21 record representing a single parsed row from {@code settlement_export.csv}
 * across client, invoice, SKU line-item, and payment settlement fields.
 */
public record SettlementCsvRow(
        int rowNumber,
        String rawCsvLine,
        String clientCode,
        String companyName,
        String billingEmail,
        BigDecimal creditLimit,
        String invoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        BigDecimal totalAmount,
        String skuCode,
        String description,
        Integer quantity,
        BigDecimal unitPrice,
        BigDecimal taxRate,
        String transactionRef,
        BigDecimal amountPaid,
        PaymentMethod paymentMethod,
        Instant settledAt
) {
}
