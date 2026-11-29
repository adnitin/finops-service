package com.finops.reconciliation.batch;

import com.finops.ledger.entity.Client;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceLineItem;
import com.finops.ledger.entity.InvoiceStatus;
import com.finops.ledger.entity.PaymentLedger;
import com.finops.ledger.repository.ClientRepository;
import com.finops.ledger.repository.InvoiceRepository;
import com.finops.ledger.repository.PaymentLedgerRepository;
import com.finops.reconciliation.dto.SettlementCsvRow;
import com.finops.reconciliation.rule.FinancialValidationRule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Spring Batch {@link ItemProcessor} that runs all configured {@link FinancialValidationRule}
 * beans against each parsed {@link SettlementCsvRow} and enriches it into an
 * {@link EnrichedSettlementBundle} ready for persistence.
 */
@Slf4j
@Component
public class FinancialRuleProcessor implements ItemProcessor<SettlementCsvRow, EnrichedSettlementBundle> {

    private static final BigDecimal DEFAULT_CREDIT_LIMIT = new BigDecimal("50000.00");

    private final List<FinancialValidationRule> validationRules;
    private final ClientRepository clientRepository;
    private final InvoiceRepository invoiceRepository;
    private final PaymentLedgerRepository paymentLedgerRepository;

    public FinancialRuleProcessor(List<FinancialValidationRule> validationRules) {
        this(validationRules, null, null, null);
    }

    @Autowired
    public FinancialRuleProcessor(
            List<FinancialValidationRule> validationRules,
            @Nullable ClientRepository clientRepository,
            @Nullable InvoiceRepository invoiceRepository,
            @Nullable PaymentLedgerRepository paymentLedgerRepository) {
        this.validationRules = validationRules != null ? List.copyOf(validationRules) : List.of();
        this.clientRepository = clientRepository;
        this.invoiceRepository = invoiceRepository;
        this.paymentLedgerRepository = paymentLedgerRepository;
        log.info("Initialized FinancialRuleProcessor with {} validation rule(s)", this.validationRules.size());
    }

    @Override
    public EnrichedSettlementBundle process(SettlementCsvRow row) {
        if (row == null) {
            return null;
        }

        log.debug("Processing row={} (invoiceNumber={}, transactionRef={})",
                row.rowNumber(), row.invoiceNumber(), row.transactionRef());

        if (paymentLedgerRepository != null && paymentLedgerRepository.existsByTransactionRef(row.transactionRef())) {
            log.warn("Skipping idempotent duplicate transactionRef={} at row={}",
                    row.transactionRef(), row.rowNumber());
            return null;
        }

        Invoice existingInvoice = findExistingInvoice(row.invoiceNumber());
        for (FinancialValidationRule rule : validationRules) {
            rule.validate(row, existingInvoice);
        }

        Client client = resolveClient(row);
        Invoice invoice = resolveInvoice(row, existingInvoice, client);
        InvoiceLineItem lineItem = buildLineItem(row, invoice);
        PaymentLedger paymentLedger = buildPaymentLedger(row, invoice);

        log.debug("Enriched row={} into bundle (invoiceNumber={}, newPaidAmount={}, status={})",
                row.rowNumber(), invoice.getInvoiceNumber(), invoice.getPaidAmount(), invoice.getStatus());

        return new EnrichedSettlementBundle(row, client, invoice, lineItem, paymentLedger);
    }

    private Invoice findExistingInvoice(String invoiceNumber) {
        if (invoiceRepository == null || invoiceNumber == null) {
            return null;
        }
        return invoiceRepository.findByInvoiceNumberIn(List.of(invoiceNumber))
                .stream()
                .findFirst()
                .orElse(null);
    }

    private Client resolveClient(SettlementCsvRow row) {
        Client existingClient = null;
        if (clientRepository != null && row.clientCode() != null) {
            existingClient = clientRepository.findByClientCodeIn(List.of(row.clientCode()))
                    .stream()
                    .findFirst()
                    .orElse(null);
        }

        if (existingClient != null) {
            existingClient.setCompanyName(row.companyName());
            existingClient.setBillingEmail(row.billingEmail());
            if (row.creditLimit() != null) {
                existingClient.setCreditLimit(row.creditLimit());
            }
            return existingClient;
        }

        return Client.builder()
                .clientCode(row.clientCode())
                .companyName(row.companyName())
                .billingEmail(row.billingEmail())
                .creditLimit(row.creditLimit() != null ? row.creditLimit() : DEFAULT_CREDIT_LIMIT)
                .build();
    }

    private Invoice resolveInvoice(SettlementCsvRow row, Invoice existingInvoice, Client client) {
        if (existingInvoice != null) {
            BigDecimal currentPaid = existingInvoice.getPaidAmount() != null
                    ? existingInvoice.getPaidAmount()
                    : BigDecimal.ZERO;
            BigDecimal updatedPaid = currentPaid.add(row.amountPaid());
            BigDecimal totalAmount = existingInvoice.getTotalAmount() != null
                    ? existingInvoice.getTotalAmount()
                    : row.totalAmount();

            existingInvoice.setPaidAmount(updatedPaid);
            existingInvoice.setStatus(computeStatus(updatedPaid, totalAmount, existingInvoice.getDueDate()));
            return existingInvoice;
        }

        BigDecimal initialPaid = row.amountPaid();
        InvoiceStatus status = computeStatus(initialPaid, row.totalAmount(), row.dueDate());

        return Invoice.builder()
                .invoiceNumber(row.invoiceNumber())
                .client(client)
                .invoiceDate(row.invoiceDate())
                .dueDate(row.dueDate())
                .totalAmount(row.totalAmount())
                .paidAmount(initialPaid)
                .status(status)
                .build();
    }

    private InvoiceLineItem buildLineItem(SettlementCsvRow row, Invoice invoice) {
        return InvoiceLineItem.builder()
                .invoice(invoice)
                .skuCode(row.skuCode())
                .description(row.description())
                .quantity(row.quantity())
                .unitPrice(row.unitPrice())
                .taxRate(row.taxRate())
                .build();
    }

    private PaymentLedger buildPaymentLedger(SettlementCsvRow row, Invoice invoice) {
        return PaymentLedger.builder()
                .transactionRef(row.transactionRef())
                .invoice(invoice)
                .amountPaid(row.amountPaid())
                .paymentMethod(row.paymentMethod())
                .settledAt(row.settledAt())
                .build();
    }

    private InvoiceStatus computeStatus(BigDecimal paidAmount, BigDecimal totalAmount, LocalDate dueDate) {
        if (paidAmount.compareTo(totalAmount) >= 0) {
            return InvoiceStatus.PAID;
        }
        if (dueDate != null && dueDate.isBefore(LocalDate.now())) {
            return InvoiceStatus.OVERDUE;
        }
        if (paidAmount.compareTo(BigDecimal.ZERO) > 0) {
            return InvoiceStatus.PARTIALLY_PAID;
        }
        return InvoiceStatus.UNPAID;
    }
}
