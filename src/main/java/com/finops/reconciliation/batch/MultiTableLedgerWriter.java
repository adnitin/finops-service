package com.finops.reconciliation.batch;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.common.exception.ResourceNotFoundException;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import com.finops.ledger.entity.Client;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceLineItem;
import com.finops.ledger.entity.InvoiceStatus;
import com.finops.ledger.entity.PaymentLedger;
import com.finops.ledger.repository.ClientRepository;
import com.finops.ledger.repository.InvoiceLineItemRepository;
import com.finops.ledger.repository.InvoiceRepository;
import com.finops.ledger.repository.PaymentLedgerRepository;
import com.finops.reconciliation.dto.SettlementCsvRow;
import com.finops.reconciliation.rule.OverpaymentRule;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.StepExecutionListener;
import org.springframework.batch.core.scope.context.StepContext;
import org.springframework.batch.core.scope.context.StepSynchronizationManager;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Chunk-oriented Spring Batch {@link ItemWriter} persisting validated {@link EnrichedSettlementBundle}
 * items across four normalized ledger tables in strict dependency order:
 * {@code clients} -> {@code invoices} -> {@code invoice_line_items} -> {@code payment_ledger}.
 */
@Slf4j
@Component
public class MultiTableLedgerWriter implements ItemWriter<EnrichedSettlementBundle>, StepExecutionListener {

    private static final BigDecimal DEFAULT_CREDIT_LIMIT = new BigDecimal("50000.00");

    private final ClientRepository clientRepository;
    private final InvoiceRepository invoiceRepository;
    private final InvoiceLineItemRepository invoiceLineItemRepository;
    private final PaymentLedgerRepository paymentLedgerRepository;
    private final IngestionBatchRepository ingestionBatchRepository;

    private final ThreadLocal<JobParameters> stepJobParameters = new ThreadLocal<>();

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public MultiTableLedgerWriter(
            ClientRepository clientRepository,
            InvoiceRepository invoiceRepository,
            InvoiceLineItemRepository invoiceLineItemRepository,
            PaymentLedgerRepository paymentLedgerRepository,
            IngestionBatchRepository ingestionBatchRepository) {
        this.clientRepository = clientRepository;
        this.invoiceRepository = invoiceRepository;
        this.invoiceLineItemRepository = invoiceLineItemRepository;
        this.paymentLedgerRepository = paymentLedgerRepository;
        this.ingestionBatchRepository = ingestionBatchRepository;
    }

    @Override
    public void beforeStep(StepExecution stepExecution) {
        if (stepExecution != null) {
            stepJobParameters.set(stepExecution.getJobParameters());
            log.debug("MultiTableLedgerWriter bound step '{}' (jobExecutionId={})",
                    stepExecution.getStepName(), stepExecution.getJobExecutionId());
        }
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        stepJobParameters.remove();
        return null;
    }

    @Override
    public void write(Chunk<? extends EnrichedSettlementBundle> chunk) {
        if (chunk == null || chunk.isEmpty()) {
            log.debug("Skipping empty chunk in MultiTableLedgerWriter");
            return;
        }

        List<? extends EnrichedSettlementBundle> items = chunk.getItems();
        log.debug("Writing chunk of {} enriched settlement bundle(s)", items.size());

        // 1. Preload existing clients and invoices into chunk-scoped Maps
        Set<String> clientCodes = new HashSet<>();
        Set<String> invoiceNumbers = new HashSet<>();
        for (EnrichedSettlementBundle bundle : items) {
            String clientCode = resolveClientCode(bundle);
            String invoiceNumber = resolveInvoiceNumber(bundle);
            if (clientCode != null) {
                clientCodes.add(clientCode);
            }
            if (invoiceNumber != null) {
                invoiceNumbers.add(invoiceNumber);
            }
        }

        Map<String, Client> clientByCode = new LinkedHashMap<>();
        if (!clientCodes.isEmpty()) {
            clientRepository.findByClientCodeIn(clientCodes)
                    .forEach(client -> clientByCode.put(client.getClientCode(), client));
        }

        Map<String, Invoice> invoiceByNumber = new LinkedHashMap<>();
        if (!invoiceNumbers.isEmpty()) {
            invoiceRepository.findByInvoiceNumberIn(invoiceNumbers)
                    .forEach(invoice -> invoiceByNumber.put(invoice.getInvoiceNumber(), invoice));
        }

        log.debug("Preloaded {} existing client(s) and {} existing invoice(s) for chunk",
                clientByCode.size(), invoiceByNumber.size());

        // Identify non-duplicate payment transactions upfront so invoice paid_amount stays accurate
        Set<String> seenTxRefsInChunk = new HashSet<>();
        Map<EnrichedSettlementBundle, Boolean> bundleHasNewPayment = new HashMap<>();
        for (EnrichedSettlementBundle bundle : items) {
            String txRef = resolveTransactionRef(bundle);
            boolean isNewPayment = txRef != null
                    && seenTxRefsInChunk.add(txRef)
                    && !paymentLedgerRepository.existsByTransactionRef(txRef);
            if (!isNewPayment && txRef != null) {
                log.warn("Skipping duplicate transactionRef={} during chunk write", txRef);
            }
            bundleHasNewPayment.put(bundle, isNewPayment);
        }

        // 2. Upsert clients
        Map<String, Client> savedClientsByCode = upsertClients(items, clientByCode);

        // 3. Upsert invoices
        Map<String, Invoice> savedInvoicesByNumber =
                upsertInvoices(items, savedClientsByCode, invoiceByNumber, bundleHasNewPayment);

        // 4. Upsert invoice_line_items
        int lineItemCount = upsertLineItems(items, savedInvoicesByNumber);

        // 5. Append payment_ledger (checking transactionRef)
        int paymentCount = appendPaymentLedger(items, savedInvoicesByNumber, bundleHasNewPayment);

        log.info("Committed chunk: {} client(s), {} invoice(s), {} line item(s), {} payment ledger entry(ies)",
                savedClientsByCode.size(), savedInvoicesByNumber.size(), lineItemCount, paymentCount);
    }

    private Map<String, Client> upsertClients(
            List<? extends EnrichedSettlementBundle> items,
            Map<String, Client> clientByCode) {

        for (EnrichedSettlementBundle bundle : items) {
            String clientCode = resolveClientCode(bundle);
            if (clientCode == null) {
                continue;
            }
            Client incoming = bundle.client();
            SettlementCsvRow row = bundle.sourceRow();

            String companyName = row != null ? row.companyName() : incoming.getCompanyName();
            String billingEmail = row != null ? row.billingEmail() : incoming.getBillingEmail();
            BigDecimal creditLimit = row != null ? row.creditLimit() : incoming.getCreditLimit();

            Client existing = clientByCode.get(clientCode);
            if (existing != null) {
                existing.setCompanyName(companyName);
                existing.setBillingEmail(billingEmail);
                if (creditLimit != null) {
                    existing.setCreditLimit(creditLimit);
                }
            } else {
                Client newClient = Client.builder()
                        .clientCode(clientCode)
                        .companyName(companyName)
                        .billingEmail(billingEmail)
                        .creditLimit(creditLimit != null ? creditLimit : DEFAULT_CREDIT_LIMIT)
                        .build();
                clientByCode.put(clientCode, newClient);
            }
        }

        if (clientByCode.isEmpty()) {
            return clientByCode;
        }

        List<Client> savedClients = clientRepository.saveAll(clientByCode.values());
        Map<String, Client> result = new LinkedHashMap<>();
        for (Client saved : savedClients) {
            result.put(saved.getClientCode(), saved);
        }
        return result;
    }

    private Map<String, Invoice> upsertInvoices(
            List<? extends EnrichedSettlementBundle> items,
            Map<String, Client> savedClientsByCode,
            Map<String, Invoice> invoiceByNumber,
            Map<EnrichedSettlementBundle, Boolean> bundleHasNewPayment) {

        for (EnrichedSettlementBundle bundle : items) {
            String invoiceNumber = resolveInvoiceNumber(bundle);
            if (invoiceNumber == null) {
                continue;
            }

            Client managedClient = savedClientsByCode.get(resolveClientCode(bundle));
            SettlementCsvRow row = bundle.sourceRow();
            Invoice incoming = bundle.invoice();

            LocalDate invoiceDate = row != null ? row.invoiceDate() : incoming.getInvoiceDate();
            LocalDate dueDate = row != null ? row.dueDate() : incoming.getDueDate();
            BigDecimal rowTotalAmount = row != null ? row.totalAmount() : incoming.getTotalAmount();
            BigDecimal paymentAmount = row != null
                    ? row.amountPaid()
                    : (bundle.paymentLedger() != null ? bundle.paymentLedger().getAmountPaid() : BigDecimal.ZERO);

            Invoice invoice = invoiceByNumber.get(invoiceNumber);
            if (invoice == null) {
                invoice = Invoice.builder()
                        .invoiceNumber(invoiceNumber)
                        .client(managedClient)
                        .invoiceDate(invoiceDate)
                        .dueDate(dueDate)
                        .totalAmount(rowTotalAmount)
                        .paidAmount(BigDecimal.ZERO)
                        .status(InvoiceStatus.UNPAID)
                        .build();
                invoiceByNumber.put(invoiceNumber, invoice);
            } else if (managedClient != null) {
                invoice.setClient(managedClient);
            }

            if (Boolean.TRUE.equals(bundleHasNewPayment.get(bundle)) && paymentAmount != null) {
                BigDecimal currentPaid = invoice.getPaidAmount() != null ? invoice.getPaidAmount() : BigDecimal.ZERO;
                BigDecimal effectiveTotal = invoice.getTotalAmount() != null ? invoice.getTotalAmount() : rowTotalAmount;
                BigDecimal projectedPaid = currentPaid.add(paymentAmount);

                if (effectiveTotal != null && projectedPaid.compareTo(effectiveTotal) > 0) {
                    int rowNumber = row != null ? row.rowNumber() : 0;
                    log.warn("Intra-chunk overpayment detected for invoiceNumber={}: {} + {} > {}",
                            invoiceNumber, currentPaid, paymentAmount, effectiveTotal);
                    throw new BusinessRuleViolationException(
                            OverpaymentRule.ERROR_CODE,
                            "Row " + rowNumber + ": cumulative payment " + projectedPaid
                                    + " exceeds invoice " + invoiceNumber + " total amount " + effectiveTotal + "."
                    );
                }

                invoice.setPaidAmount(projectedPaid);
                invoice.setStatus(computeStatus(projectedPaid, effectiveTotal, invoice.getDueDate()));
            }
        }

        if (invoiceByNumber.isEmpty()) {
            return invoiceByNumber;
        }

        List<Invoice> savedInvoices = invoiceRepository.saveAll(invoiceByNumber.values());
        Map<String, Invoice> result = new LinkedHashMap<>();
        for (Invoice saved : savedInvoices) {
            result.put(saved.getInvoiceNumber(), saved);
        }
        return result;
    }

    private int upsertLineItems(
            List<? extends EnrichedSettlementBundle> items,
            Map<String, Invoice> savedInvoicesByNumber) {

        Map<String, InvoiceLineItem> existingByInvoiceIdAndSku = loadExistingLineItems(savedInvoicesByNumber);
        Map<String, InvoiceLineItem> lineItemsToSave = new LinkedHashMap<>();

        for (EnrichedSettlementBundle bundle : items) {
            InvoiceLineItem incoming = bundle.lineItem();
            if (incoming == null) {
                continue;
            }
            String invoiceNumber = resolveInvoiceNumber(bundle);
            Invoice managedInvoice = savedInvoicesByNumber.get(invoiceNumber);
            SettlementCsvRow row = bundle.sourceRow();

            String skuCode = row != null ? row.skuCode() : incoming.getSkuCode();
            String description = row != null ? row.description() : incoming.getDescription();
            Integer quantity = row != null ? row.quantity() : incoming.getQuantity();
            BigDecimal unitPrice = row != null ? row.unitPrice() : incoming.getUnitPrice();
            BigDecimal taxRate = row != null ? row.taxRate() : incoming.getTaxRate();

            String chunkKey = invoiceNumber + "::" + skuCode;
            InvoiceLineItem target = lineItemsToSave.get(chunkKey);

            if (target == null && managedInvoice != null && managedInvoice.getId() != null) {
                target = existingByInvoiceIdAndSku.get(managedInvoice.getId() + "::" + skuCode);
            }

            if (target != null) {
                target.setInvoice(managedInvoice);
                target.setDescription(description);
                target.setQuantity(quantity);
                target.setUnitPrice(unitPrice);
                target.setTaxRate(taxRate);
                lineItemsToSave.put(chunkKey, target);
            } else {
                InvoiceLineItem newItem = InvoiceLineItem.builder()
                        .invoice(managedInvoice)
                        .skuCode(skuCode)
                        .description(description)
                        .quantity(quantity)
                        .unitPrice(unitPrice)
                        .taxRate(taxRate)
                        .build();
                lineItemsToSave.put(chunkKey, newItem);
            }
        }

        if (lineItemsToSave.isEmpty()) {
            return 0;
        }
        return invoiceLineItemRepository.saveAll(lineItemsToSave.values()).size();
    }

    private int appendPaymentLedger(
            List<? extends EnrichedSettlementBundle> items,
            Map<String, Invoice> savedInvoicesByNumber,
            Map<EnrichedSettlementBundle, Boolean> bundleHasNewPayment) {

        IngestionBatch cachedBatch = null;
        List<PaymentLedger> entriesToAppend = new ArrayList<>();

        for (EnrichedSettlementBundle bundle : items) {
            if (!Boolean.TRUE.equals(bundleHasNewPayment.get(bundle))) {
                continue;
            }
            PaymentLedger incoming = bundle.paymentLedger();
            if (incoming == null) {
                continue;
            }

            Invoice managedInvoice = savedInvoicesByNumber.get(resolveInvoiceNumber(bundle));
            IngestionBatch batch = incoming.getBatch();
            if (batch == null) {
                if (cachedBatch == null) {
                    cachedBatch = resolveActiveIngestionBatch();
                }
                batch = cachedBatch;
            }

            PaymentLedger entry = PaymentLedger.builder()
                    .transactionRef(resolveTransactionRef(bundle))
                    .invoice(managedInvoice)
                    .batch(batch)
                    .amountPaid(incoming.getAmountPaid())
                    .paymentMethod(incoming.getPaymentMethod())
                    .settledAt(incoming.getSettledAt())
                    .build();
            entriesToAppend.add(entry);
        }

        if (entriesToAppend.isEmpty()) {
            return 0;
        }
        return paymentLedgerRepository.saveAll(entriesToAppend).size();
    }

    private Map<String, InvoiceLineItem> loadExistingLineItems(Map<String, Invoice> savedInvoicesByNumber) {
        Map<String, InvoiceLineItem> existingMap = new HashMap<>();
        if (entityManager == null || savedInvoicesByNumber.isEmpty()) {
            return existingMap;
        }

        List<Long> invoiceIds = savedInvoicesByNumber.values().stream()
                .map(Invoice::getId)
                .filter(Objects::nonNull)
                .toList();

        if (invoiceIds.isEmpty()) {
            return existingMap;
        }

        List<InvoiceLineItem> existing = entityManager
                .createQuery("SELECT li FROM InvoiceLineItem li WHERE li.invoice.id IN :invoiceIds",
                        InvoiceLineItem.class)
                .setParameter("invoiceIds", invoiceIds)
                .getResultList();

        for (InvoiceLineItem item : existing) {
            if (item.getInvoice() != null && item.getInvoice().getId() != null) {
                existingMap.put(item.getInvoice().getId() + "::" + item.getSkuCode(), item);
            }
        }
        return existingMap;
    }

    private IngestionBatch resolveActiveIngestionBatch() {
        JobParameters params = resolveJobParameters();
        if (params != null) {
            Long batchId = params.getLong("batchId");
            if (batchId != null && batchId > 0) {
                return ingestionBatchRepository.findById(batchId)
                        .orElseThrow(() -> new ResourceNotFoundException("Ingestion batch not found for id: " + batchId));
            }
            String batchUuidStr = params.getString("batchUuid");
            if (batchUuidStr != null && !batchUuidStr.isBlank()) {
                UUID batchUuid = UUID.fromString(batchUuidStr.trim());
                return ingestionBatchRepository.findByBatchUuid(batchUuid)
                        .orElseThrow(() -> new ResourceNotFoundException("Ingestion batch not found for uuid: " + batchUuid));
            }
        }
        throw new IllegalStateException("Active IngestionBatch is required to append payment_ledger entries.");
    }

    @Nullable
    private JobParameters resolveJobParameters() {
        StepContext context = StepSynchronizationManager.getContext();
        if (context != null && context.getStepExecution() != null) {
            return context.getStepExecution().getJobParameters();
        }
        return stepJobParameters.get();
    }

    private String resolveClientCode(EnrichedSettlementBundle bundle) {
        if (bundle.sourceRow() != null && bundle.sourceRow().clientCode() != null) {
            return bundle.sourceRow().clientCode();
        }
        return bundle.client() != null ? bundle.client().getClientCode() : null;
    }

    private String resolveInvoiceNumber(EnrichedSettlementBundle bundle) {
        if (bundle.sourceRow() != null && bundle.sourceRow().invoiceNumber() != null) {
            return bundle.sourceRow().invoiceNumber();
        }
        return bundle.invoice() != null ? bundle.invoice().getInvoiceNumber() : null;
    }

    private String resolveTransactionRef(EnrichedSettlementBundle bundle) {
        if (bundle.sourceRow() != null && bundle.sourceRow().transactionRef() != null) {
            return bundle.sourceRow().transactionRef();
        }
        return bundle.paymentLedger() != null ? bundle.paymentLedger().getTransactionRef() : null;
    }

    private InvoiceStatus computeStatus(BigDecimal paidAmount, BigDecimal totalAmount, LocalDate dueDate) {
        if (totalAmount != null && paidAmount.compareTo(totalAmount) >= 0) {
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
