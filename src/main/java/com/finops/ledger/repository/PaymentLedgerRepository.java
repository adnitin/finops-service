package com.finops.ledger.repository;

import com.finops.ledger.entity.PaymentLedger;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link PaymentLedger} entities.
 */
public interface PaymentLedgerRepository extends JpaRepository<PaymentLedger, Long> {

    boolean existsByTransactionRef(String transactionRef);
}
