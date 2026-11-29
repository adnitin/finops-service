package com.finops.reconciliation.rule;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ledger.entity.Invoice;
import com.finops.reconciliation.dto.SettlementCsvRow;
import org.springframework.lang.Nullable;

/**
 * Strategy contract for validating financial and business invariants on a parsed
 * {@link SettlementCsvRow} prior to ledger persistence.
 */
public interface FinancialValidationRule {

    /**
     * Validates the settlement row against business rules, optionally considering the current
     * persisted/accumulated {@link Invoice} state.
     *
     * @param row             parsed settlement CSV row
     * @param existingInvoice existing invoice for {@code row.invoiceNumber()}, or {@code null} for new invoices
     * @throws BusinessRuleViolationException when a domain or financial invariant is violated
     */
    void validate(SettlementCsvRow row, @Nullable Invoice existingInvoice);

    /**
     * Convenience overload when no prior invoice state exists.
     */
    default void validate(SettlementCsvRow row) {
        validate(row, null);
    }
}
