package com.finops.reconciliation.rule;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ledger.entity.Invoice;
import com.finops.reconciliation.dto.SettlementCsvRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Validates that monetary amounts, tax rates, and line-item quantities conform to
 * the database check constraints ({@code amount_paid > 0}, {@code quantity > 0},
 * and non-negative {@code total_amount}, {@code unit_price}, {@code tax_rate}, {@code credit_limit}).
 */
@Slf4j
@Component
@Order(1)
public class MonetaryValueRule implements FinancialValidationRule {

    public static final String ERROR_CODE = "INVALID_MONETARY_VALUE";

    @Override
    public void validate(SettlementCsvRow row, @Nullable Invoice existingInvoice) {
        if (row == null) {
            throw new IllegalArgumentException("SettlementCsvRow must not be null");
        }

        requireNonNegative(row.totalAmount(), "total_amount", row);
        requireNonNegative(row.unitPrice(), "unit_price", row);
        requireNonNegative(row.taxRate(), "tax_rate", row);

        if (row.creditLimit() != null && row.creditLimit().compareTo(BigDecimal.ZERO) < 0) {
            reject(row, "credit_limit must not be negative (got " + row.creditLimit() + ")");
        }

        if (row.amountPaid() == null || row.amountPaid().compareTo(BigDecimal.ZERO) <= 0) {
            reject(row, "amount_paid must be strictly greater than zero (got " + row.amountPaid() + ")");
        }

        if (row.quantity() == null || row.quantity() <= 0) {
            reject(row, "quantity must be strictly greater than zero (got " + row.quantity() + ")");
        }

        log.debug("MonetaryValueRule passed for row={}, invoiceNumber={}, amountPaid={}",
                row.rowNumber(), row.invoiceNumber(), row.amountPaid());
    }

    private void requireNonNegative(BigDecimal value, String fieldName, SettlementCsvRow row) {
        if (value == null || value.compareTo(BigDecimal.ZERO) < 0) {
            reject(row, fieldName + " must not be null or negative (got " + value + ")");
        }
    }

    private void reject(SettlementCsvRow row, String reason) {
        log.warn("MonetaryValueRule rejected row={} (invoiceNumber={}): {}",
                row.rowNumber(), row.invoiceNumber(), reason);
        throw new BusinessRuleViolationException(
                ERROR_CODE,
                "Row " + row.rowNumber() + ": " + reason
        );
    }
}
