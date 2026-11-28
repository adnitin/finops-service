package com.finops.ledger.entity;

/**
 * Payment settlement methods supported by the FinOps ledger.
 * Matches the {@code chk_payment_ledger_method} check constraint in V1 schema.
 */
public enum PaymentMethod {
    NEFT,
    WIRE,
    ACH,
    CARD
}
