package com.finops.ledger.mapper;

import com.finops.ledger.dto.ClientLedgerResponse;
import com.finops.ledger.dto.InvoiceLedgerResponse;
import com.finops.ledger.dto.InvoiceLineItemResponse;
import com.finops.ledger.dto.PaymentLedgerEntryResponse;
import com.finops.ledger.entity.Client;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceLineItem;
import com.finops.ledger.entity.PaymentLedger;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.math.BigDecimal;
import java.util.List;

/**
 * MapStruct mapper converting normalized ledger JPA entities into immutable API response records.
 */
@Mapper
public interface LedgerMapper {

    InvoiceLineItemResponse toLineItemResponse(InvoiceLineItem lineItem);

    @Mapping(target = "batchUuid", source = "batch.batchUuid")
    PaymentLedgerEntryResponse toPaymentResponse(PaymentLedger paymentLedger);

    @Mapping(target = "id", source = "invoice.id")
    @Mapping(target = "invoiceNumber", source = "invoice.invoiceNumber")
    @Mapping(target = "invoiceDate", source = "invoice.invoiceDate")
    @Mapping(target = "dueDate", source = "invoice.dueDate")
    @Mapping(target = "totalAmount", source = "invoice.totalAmount")
    @Mapping(target = "paidAmount", source = "invoice.paidAmount")
    @Mapping(target = "status", source = "invoice.status")
    @Mapping(target = "remainingBalance", expression = "java(computeRemainingBalance(invoice))")
    @Mapping(target = "lineItems", expression = "java(safeList(lineItems))")
    @Mapping(target = "payments", expression = "java(safeList(payments))")
    InvoiceLedgerResponse toInvoiceResponse(
            Invoice invoice,
            List<InvoiceLineItemResponse> lineItems,
            List<PaymentLedgerEntryResponse> payments
    );

    @Mapping(target = "clientCode", source = "client.clientCode")
    @Mapping(target = "companyName", source = "client.companyName")
    @Mapping(target = "billingEmail", source = "client.billingEmail")
    @Mapping(target = "creditLimit", source = "client.creditLimit")
    @Mapping(target = "updatedAt", source = "client.updatedAt")
    @Mapping(target = "totalInvoicedAmount", expression = "java(sumTotalInvoiced(invoices))")
    @Mapping(target = "totalPaidAmount", expression = "java(sumTotalPaid(invoices))")
    @Mapping(target = "outstandingBalance", expression = "java(sumOutstanding(invoices))")
    @Mapping(target = "invoiceCount", expression = "java(invoices != null ? invoices.size() : 0)")
    @Mapping(target = "invoices", expression = "java(safeList(invoices))")
    ClientLedgerResponse toClientLedgerResponse(
            Client client,
            List<InvoiceLedgerResponse> invoices
    );

    default BigDecimal computeRemainingBalance(Invoice invoice) {
        if (invoice == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal total = invoice.getTotalAmount() != null ? invoice.getTotalAmount() : BigDecimal.ZERO;
        BigDecimal paid = invoice.getPaidAmount() != null ? invoice.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal diff = total.subtract(paid);
        return diff.compareTo(BigDecimal.ZERO) > 0 ? diff : BigDecimal.ZERO;
    }

    default BigDecimal sumTotalInvoiced(List<InvoiceLedgerResponse> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return invoices.stream()
                .map(InvoiceLedgerResponse::totalAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    default BigDecimal sumTotalPaid(List<InvoiceLedgerResponse> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return invoices.stream()
                .map(InvoiceLedgerResponse::paidAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    default BigDecimal sumOutstanding(List<InvoiceLedgerResponse> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return invoices.stream()
                .map(InvoiceLedgerResponse::remainingBalance)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    default <T> List<T> safeList(List<T> items) {
        return items != null ? List.copyOf(items) : List.of();
    }
}
