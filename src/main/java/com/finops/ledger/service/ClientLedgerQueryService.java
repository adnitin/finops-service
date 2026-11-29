package com.finops.ledger.service;

import com.finops.common.exception.ResourceNotFoundException;
import com.finops.ledger.dto.ClientLedgerResponse;
import com.finops.ledger.dto.InvoiceLedgerResponse;
import com.finops.ledger.dto.InvoiceLineItemResponse;
import com.finops.ledger.dto.PaymentLedgerEntryResponse;
import com.finops.ledger.entity.Client;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceLineItem;
import com.finops.ledger.entity.PaymentLedger;
import com.finops.ledger.mapper.LedgerMapper;
import com.finops.ledger.repository.ClientRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only query service assembling a client's consolidated AR ledger across
 * {@code clients}, {@code invoices}, {@code invoice_line_items}, and {@code payment_ledger}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ClientLedgerQueryService {

    private final ClientRepository clientRepository;
    private final LedgerMapper ledgerMapper;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Loads the complete AR ledger view for the specified {@code clientCode}.
     *
     * @param clientCode unique B2B client code
     * @return consolidated {@link ClientLedgerResponse}
     */
    public ClientLedgerResponse getClientLedger(String clientCode) {
        if (clientCode == null || clientCode.isBlank()) {
            log.warn("Client ledger lookup rejected: blank clientCode");
            throw new ResourceNotFoundException("Client code must not be blank.");
        }

        String normalizedCode = clientCode.trim();
        log.debug("Querying read-only client ledger for clientCode={}", normalizedCode);

        Client client = clientRepository.findByClientCodeIn(List.of(normalizedCode))
                .stream()
                .findFirst()
                .orElseThrow(() -> {
                    log.warn("Client ledger lookup failed: clientCode={} not found", normalizedCode);
                    return new ResourceNotFoundException("Client not found: " + normalizedCode);
                });

        List<Invoice> invoices = entityManager.createQuery(
                        "SELECT i FROM Invoice i WHERE i.client.id = :clientId ORDER BY i.invoiceDate DESC, i.id DESC",
                        Invoice.class)
                .setParameter("clientId", client.getId())
                .getResultList();

        if (invoices.isEmpty()) {
            log.debug("Client clientCode={} has no invoices; returning empty ledger", normalizedCode);
            return ledgerMapper.toClientLedgerResponse(client, List.of());
        }

        List<Long> invoiceIds = invoices.stream().map(Invoice::getId).toList();
        Map<Long, List<InvoiceLineItemResponse>> lineItemsByInvoiceId = loadLineItemsByInvoiceId(invoiceIds);
        Map<Long, List<PaymentLedgerEntryResponse>> paymentsByInvoiceId = loadPaymentsByInvoiceId(invoiceIds);

        List<InvoiceLedgerResponse> invoiceResponses = new ArrayList<>(invoices.size());
        for (Invoice invoice : invoices) {
            Long invoiceId = invoice.getId();
            invoiceResponses.add(ledgerMapper.toInvoiceResponse(
                    invoice,
                    lineItemsByInvoiceId.getOrDefault(invoiceId, List.of()),
                    paymentsByInvoiceId.getOrDefault(invoiceId, List.of())
            ));
        }

        ClientLedgerResponse response = ledgerMapper.toClientLedgerResponse(client, invoiceResponses);
        log.info("Assembled ledger for clientCode={} ({} invoice(s), totalInvoiced={}, totalPaid={}, outstanding={})",
                response.clientCode(), response.invoiceCount(), response.totalInvoicedAmount(),
                response.totalPaidAmount(), response.outstandingBalance());

        return response;
    }

    private Map<Long, List<InvoiceLineItemResponse>> loadLineItemsByInvoiceId(List<Long> invoiceIds) {
        List<InvoiceLineItem> items = entityManager.createQuery(
                        "SELECT li FROM InvoiceLineItem li WHERE li.invoice.id IN :invoiceIds ORDER BY li.id ASC",
                        InvoiceLineItem.class)
                .setParameter("invoiceIds", invoiceIds)
                .getResultList();

        Map<Long, List<InvoiceLineItemResponse>> grouped = new LinkedHashMap<>();
        for (InvoiceLineItem item : items) {
            Long invoiceId = item.getInvoice().getId();
            grouped.computeIfAbsent(invoiceId, ignored -> new ArrayList<>())
                    .add(ledgerMapper.toLineItemResponse(item));
        }
        return grouped;
    }

    private Map<Long, List<PaymentLedgerEntryResponse>> loadPaymentsByInvoiceId(List<Long> invoiceIds) {
        List<PaymentLedger> payments = entityManager.createQuery(
                        "SELECT p FROM PaymentLedger p JOIN FETCH p.batch "
                                + "WHERE p.invoice.id IN :invoiceIds ORDER BY p.settledAt DESC, p.id DESC",
                        PaymentLedger.class)
                .setParameter("invoiceIds", invoiceIds)
                .getResultList();

        Map<Long, List<PaymentLedgerEntryResponse>> grouped = new LinkedHashMap<>();
        for (PaymentLedger payment : payments) {
            Long invoiceId = payment.getInvoice().getId();
            grouped.computeIfAbsent(invoiceId, ignored -> new ArrayList<>())
                    .add(ledgerMapper.toPaymentResponse(payment));
        }
        return grouped;
    }
}
