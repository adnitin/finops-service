package com.finops.reconciliation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finops.AbstractPostgresIntegrationTest;
import com.finops.audit.entity.AuditLog;
import com.finops.audit.repository.AuditLogRepository;
import com.finops.auth.entity.AppUser;
import com.finops.auth.entity.Role;
import com.finops.auth.repository.AppUserRepository;
import com.finops.auth.security.JwtTokenFactory;
import com.finops.auth.security.TotpService;
import com.finops.ingestion.dto.BatchStatusResponse;
import com.finops.ingestion.dto.BatchUploadResponse;
import com.finops.ingestion.entity.BatchStatus;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import com.finops.ledger.entity.Client;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceStatus;
import com.finops.ledger.repository.ClientRepository;
import com.finops.ledger.repository.InvoiceLineItemRepository;
import com.finops.ledger.repository.InvoiceRepository;
import com.finops.ledger.repository.PaymentLedgerRepository;
import com.finops.reconciliation.entity.ReconciliationDiscrepancy;
import com.finops.reconciliation.repository.ReconciliationDiscrepancyRepository;
import com.finops.reconciliation.rule.MonetaryValueRule;
import com.finops.reconciliation.rule.OverpaymentRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReconciliationBatchIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TotpService totpService;

    @Autowired
    private JwtTokenFactory jwtTokenFactory;

    @Autowired
    private IngestionBatchRepository ingestionBatchRepository;

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private InvoiceLineItemRepository invoiceLineItemRepository;

    @Autowired
    private PaymentLedgerRepository paymentLedgerRepository;

    @Autowired
    private ReconciliationDiscrepancyRepository discrepancyRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName("Should execute atomic 4-table load, quarantine 2 rows, write audit_logs, and return 409 on duplicate CSV upload")
    void shouldReconcileBatchQuarantineInvalidRowsWriteAuditAndRejectDuplicate() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser analyst = appUserRepository.save(AppUser.builder()
                .username("batch_analyst_" + uniqueSuffix)
                .passwordHash(passwordEncoder.encode("FinOpsBatch!2026"))
                .totpSecret(totpService.generateSecret())
                .twoFactorEnabled(true)
                .role(Role.ROLE_FINANCE_ANALYST)
                .build());

        String bearerToken = "Bearer " + jwtTokenFactory.generateStage2Token(analyst);
        byte[] csvBytes = new ClassPathResource("sample_settlement.csv").getContentAsByteArray();

        MockMultipartFile csvFile = new MockMultipartFile(
                "file",
                "sample_settlement.csv",
                "text/csv",
                csvBytes
        );

        // 1. Upload CSV -> 202 Accepted
        MvcResult uploadResult = mockMvc.perform(multipart("/api/v1/batches/upload")
                        .file(csvFile)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.fileName").value("sample_settlement.csv"))
                .andExpect(jsonPath("$.status").value(BatchStatus.PROCESSING.name()))
                .andReturn();

        BatchUploadResponse uploadResponse = objectMapper.readValue(
                uploadResult.getResponse().getContentAsString(),
                BatchUploadResponse.class
        );
        UUID batchUuid = uploadResponse.batchUuid();
        assertThat(batchUuid).isNotNull();

        // 2. Poll batch status until async Spring Batch job reaches terminal state
        BatchStatusResponse finalStatus = awaitBatchCompletion(batchUuid, bearerToken, Duration.ofSeconds(20));
        assertThat(finalStatus.status()).isEqualTo(BatchStatus.COMPLETED_WITH_ERRORS);
        assertThat(finalStatus.totalRows()).isEqualTo(5);
        assertThat(finalStatus.reconciledRows()).isEqualTo(3);
        assertThat(finalStatus.quarantinedRows()).isEqualTo(2);

        // 3. Verify atomic 4-table persistence (clients -> invoices -> invoice_line_items -> payment_ledger)
        List<Client> persistedClients = clientRepository.findByClientCodeIn(
                List.of("CL-ALPHA", "CL-BETA", "CL-GAMMA", "CL-DELTA")
        );
        assertThat(persistedClients)
                .extracting(Client::getClientCode)
                .containsExactlyInAnyOrder("CL-ALPHA", "CL-BETA");

        List<Invoice> persistedInvoices = invoiceRepository.findByInvoiceNumberIn(
                List.of("INV-ALPHA-001", "INV-BETA-001", "INV-GAMMA-ERR", "INV-DELTA-ERR")
        );
        assertThat(persistedInvoices)
                .extracting(Invoice::getInvoiceNumber)
                .containsExactlyInAnyOrder("INV-ALPHA-001", "INV-BETA-001");

        Invoice alphaInvoice = persistedInvoices.stream()
                .filter(inv -> "INV-ALPHA-001".equals(inv.getInvoiceNumber()))
                .findFirst()
                .orElseThrow();
        assertThat(alphaInvoice.getPaidAmount()).isEqualByComparingTo(new BigDecimal("1200.00"));
        assertThat(alphaInvoice.getStatus()).isEqualTo(InvoiceStatus.PAID);

        Invoice betaInvoice = persistedInvoices.stream()
                .filter(inv -> "INV-BETA-001".equals(inv.getInvoiceNumber()))
                .findFirst()
                .orElseThrow();
        assertThat(betaInvoice.getPaidAmount()).isEqualByComparingTo(new BigDecimal("450.00"));
        assertThat(betaInvoice.getStatus()).isEqualTo(InvoiceStatus.PARTIALLY_PAID);

        assertThat(invoiceLineItemRepository.count()).isEqualTo(3L);
        assertThat(paymentLedgerRepository.existsByTransactionRef("UTR-ALPHA-001")).isTrue();
        assertThat(paymentLedgerRepository.existsByTransactionRef("UTR-ALPHA-002")).isTrue();
        assertThat(paymentLedgerRepository.existsByTransactionRef("UTR-BETA-001")).isTrue();
        assertThat(paymentLedgerRepository.existsByTransactionRef("UTR-GAMMA-OVR")).isFalse();
        assertThat(paymentLedgerRepository.existsByTransactionRef("UTR-DELTA-NEG")).isFalse();

        // Also verify ledger query endpoint reflects all 4 tables
        mockMvc.perform(get("/api/v1/clients/{clientCode}/ledger", "CL-ALPHA")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientCode").value("CL-ALPHA"))
                .andExpect(jsonPath("$.invoiceCount").value(1))
                .andExpect(jsonPath("$.totalPaidAmount").value(1200.00))
                .andExpect(jsonPath("$.invoices[0].lineItems.length()").value(2))
                .andExpect(jsonPath("$.invoices[0].payments.length()").value(2));

        // 4. Verify 2 quarantined rows persisted in reconciliation_discrepancies
        Page<ReconciliationDiscrepancy> discrepancies = discrepancyRepository.findByBatchBatchUuid(
                batchUuid,
                PageRequest.of(0, 10)
        );
        assertThat(discrepancies.getTotalElements()).isEqualTo(2L);
        assertThat(discrepancies.getContent())
                .extracting(ReconciliationDiscrepancy::getErrorCode)
                .containsExactlyInAnyOrder(
                        OverpaymentRule.ERROR_CODE,
                        MonetaryValueRule.ERROR_CODE
                );
        assertThat(discrepancies.getContent())
                .allMatch(d -> !d.isResolved() && d.getRowNumber() > 0 && d.getRawCsvLine() != null);

        mockMvc.perform(get("/api/v1/batches/{batchUuid}/discrepancies", batchUuid)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        // 5. Verify async SOX AuditLog persisted in audit_logs
        AuditLog batchAuditLog = awaitAuditLogForResource(batchUuid.toString(), Duration.ofSeconds(10));
        assertThat(batchAuditLog.getAction()).isEqualTo("BATCH_RECONCILIATION_COMPLETED_WITH_ERRORS");
        assertThat(batchAuditLog.getResourceType()).isEqualTo("BATCH");
        assertThat(batchAuditLog.getStatusCode()).isEqualTo(207);

        // 6. Verify 409 Conflict on duplicate SHA-256 upload
        MockMultipartFile duplicateCsv = new MockMultipartFile(
                "file",
                "sample_settlement_copy.csv",
                MediaType.TEXT_PLAIN_VALUE,
                new String(csvBytes, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/v1/batches/upload")
                        .file(duplicateCsv)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken))
                .andExpect(status().isConflict());
    }

    private BatchStatusResponse awaitBatchCompletion(
            UUID batchUuid,
            String bearerToken,
            Duration timeout) throws Exception {

        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            MvcResult result = mockMvc.perform(get("/api/v1/batches/{batchUuid}", batchUuid)
                            .header(HttpHeaders.AUTHORIZATION, bearerToken))
                    .andExpect(status().isOk())
                    .andReturn();

            BatchStatusResponse statusResponse = objectMapper.readValue(
                    result.getResponse().getContentAsString(),
                    BatchStatusResponse.class
            );
            if (statusResponse.status() != BatchStatus.PROCESSING) {
                return statusResponse;
            }
            Thread.sleep(150L);
        }

        IngestionBatch lastState = ingestionBatchRepository.findByBatchUuid(batchUuid).orElse(null);
        throw new AssertionError("Timed out waiting for batch " + batchUuid
                + " to complete; last DB state=" + (lastState != null ? lastState.getStatus() : "null"));
    }

    private AuditLog awaitAuditLogForResource(String resourceId, Duration timeout) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            AuditLog found = auditLogRepository.findAll().stream()
                    .filter(entry -> "BATCH".equals(entry.getResourceType())
                            && resourceId.equals(entry.getResourceId()))
                    .findFirst()
                    .orElse(null);
            if (found != null) {
                return found;
            }
            Thread.sleep(100L);
        }
        throw new AssertionError("Timed out waiting for async AuditLog entry for batch resourceId=" + resourceId);
    }
}
