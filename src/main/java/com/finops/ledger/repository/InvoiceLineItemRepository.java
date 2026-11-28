package com.finops.ledger.repository;

import com.finops.ledger.entity.InvoiceLineItem;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link InvoiceLineItem} entities.
 */
public interface InvoiceLineItemRepository extends JpaRepository<InvoiceLineItem, Long> {
}
