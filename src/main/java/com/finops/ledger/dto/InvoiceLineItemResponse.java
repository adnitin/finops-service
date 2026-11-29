package com.finops.ledger.dto;

import java.math.BigDecimal;

/**
 * Read-only DTO representing an individual SKU line item belonging to an AR invoice.
 */
public record InvoiceLineItemResponse(
        Long id,
        String skuCode,
        String description,
        Integer quantity,
        BigDecimal unitPrice,
        BigDecimal taxRate
) {
}
