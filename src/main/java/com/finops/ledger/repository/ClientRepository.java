package com.finops.ledger.repository;

import com.finops.ledger.entity.Client;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data JPA repository for {@link Client} entities.
 */
public interface ClientRepository extends JpaRepository<Client, Long> {

    List<Client> findByClientCodeIn(Collection<String> clientCodes);
}
