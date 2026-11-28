package com.finops.ledger.entity;

/**
 * Lifecycle statuses for an accounts receivable invoice.
 * Matches the {@code chk_invoices_status} check constraint in V1 schema.
 */
public enum InvoiceStatus {
    UNPAID,
    PARTIALLY_PAID,
    PAID,
    OVERDUE
}
