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
 * Validates that applying {@code row.amountPaid()} to an invoice will not cause
 * cumulative {@code paid_amount} to exceed {@code total_amount} ({@code chk_invoices_amounts}).
 */
@Slf4j
@Component
@Order(3)
public class OverpaymentRule implements FinancialValidationRule {

    public static final String ERROR_CODE = "OVERPAYMENT_DETECTED";

    @Override
    public void validate(SettlementCsvRow row, @Nullable Invoice existingInvoice) {
        if (row == null) {
            throw new IllegalArgumentException("SettlementCsvRow must not be null");
        }

        BigDecimal currentPaid = (existingInvoice != null && existingInvoice.getPaidAmount() != null)
                ? existingInvoice.getPaidAmount()
                : BigDecimal.ZERO;

        BigDecimal effectiveTotal = (existingInvoice != null && existingInvoice.getTotalAmount() != null)
                ? existingInvoice.getTotalAmount()
                : row.totalAmount();

        if (row.amountPaid() == null || effectiveTotal == null) {
            return;
        }

        BigDecimal projectedPaid = currentPaid.add(row.amountPaid());
        if (projectedPaid.compareTo(effectiveTotal) > 0) {
            log.warn("OverpaymentRule rejected row={} (invoiceNumber={}): currentPaid={} + amountPaid={} = {} exceeds totalAmount={}",
                    row.rowNumber(), row.invoiceNumber(), currentPaid, row.amountPaid(), projectedPaid, effectiveTotal);
            throw new BusinessRuleViolationException(
                    ERROR_CODE,
                    "Row " + row.rowNumber() + ": cumulative payment " + projectedPaid
                            + " exceeds invoice " + row.invoiceNumber() + " total amount " + effectiveTotal + "."
            );
        }

        log.debug("OverpaymentRule passed for row={}, invoiceNumber={} (projectedPaid={}/{})",
                row.rowNumber(), row.invoiceNumber(), projectedPaid, effectiveTotal);
    }
}
