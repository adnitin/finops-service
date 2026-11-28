package com.finops.ledger.repository;

import com.finops.ledger.entity.Invoice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data JPA repository for {@link Invoice} entities.
 */
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    List<Invoice> findByInvoiceNumberIn(Collection<String> invoiceNumbers);
}
