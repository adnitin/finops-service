package com.finops.reconciliation.rule;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ledger.entity.Invoice;
import com.finops.reconciliation.dto.SettlementCsvRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * Validates invoice date ordering ({@code due_date >= invoice_date}),
 * matching {@code chk_invoices_dates} in the V1 database schema.
 */
@Slf4j
@Component
@Order(2)
public class InvoiceDateRule implements FinancialValidationRule {

    public static final String ERROR_CODE = "INVALID_INVOICE_DATE";

    @Override
    public void validate(SettlementCsvRow row, @Nullable Invoice existingInvoice) {
        if (row == null) {
            throw new IllegalArgumentException("SettlementCsvRow must not be null");
        }

        if (row.invoiceDate() == null || row.dueDate() == null) {
            log.warn("InvoiceDateRule rejected row={} (invoiceNumber={}): missing invoice_date or due_date",
                    row.rowNumber(), row.invoiceNumber());
            throw new BusinessRuleViolationException(
                    ERROR_CODE,
                    "Row " + row.rowNumber() + ": invoice_date and due_date must both be present."
            );
        }

        if (row.dueDate().isBefore(row.invoiceDate())) {
            log.warn("InvoiceDateRule rejected row={} (invoiceNumber={}): dueDate={} is before invoiceDate={}",
                    row.rowNumber(), row.invoiceNumber(), row.dueDate(), row.invoiceDate());
            throw new BusinessRuleViolationException(
                    ERROR_CODE,
                    "Row " + row.rowNumber() + ": due_date (" + row.dueDate()
                            + ") must be on or after invoice_date (" + row.invoiceDate() + ")."
            );
        }

        log.debug("InvoiceDateRule passed for row={}, invoiceNumber={} ({} -> {})",
                row.rowNumber(), row.invoiceNumber(), row.invoiceDate(), row.dueDate());
    }
}
