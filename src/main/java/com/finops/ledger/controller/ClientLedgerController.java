package com.finops.ledger.controller;

import com.finops.ledger.dto.ClientLedgerResponse;
import com.finops.ledger.service.ClientLedgerQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only REST controller exposing client AR ledger query endpoints for finance analysts and auditors.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/clients")
@RequiredArgsConstructor
public class ClientLedgerController {

    private final ClientLedgerQueryService clientLedgerQueryService;

    @GetMapping("/{clientCode}/ledger")
    @PreAuthorize("hasAnyRole('FINANCE_ANALYST', 'AUDITOR')")
    public ResponseEntity<ClientLedgerResponse> getClientLedger(
            @PathVariable String clientCode,
            Authentication authentication) {

        String username = authentication != null ? authentication.getName() : "unknown";
        log.debug("GET /api/v1/clients/{}/ledger requested by user={}", clientCode, username);

        ClientLedgerResponse response = clientLedgerQueryService.getClientLedger(clientCode);
        log.info("Returned ledger for clientCode={} ({} invoice(s), outstandingBalance={}) to user={}",
                response.clientCode(), response.invoiceCount(), response.outstandingBalance(), username);

        return ResponseEntity.ok(response);
    }
}
