package com.finops.reconciliation.batch;

import com.finops.ledger.entity.Client;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceLineItem;
import com.finops.ledger.entity.PaymentLedger;
import com.finops.reconciliation.dto.SettlementCsvRow;

/**
 * Validated and enriched settlement record produced by {@link FinancialRuleProcessor}
 * containing the domain entities ready for transactional ledger persistence.
 */
public record EnrichedSettlementBundle(
        SettlementCsvRow sourceRow,
        Client client,
        Invoice invoice,
        InvoiceLineItem lineItem,
        PaymentLedger paymentLedger
) {
}
