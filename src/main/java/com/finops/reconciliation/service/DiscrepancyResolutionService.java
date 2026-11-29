package com.finops.reconciliation.service;

import com.finops.audit.event.AuditEvent;
import com.finops.auth.entity.AppUser;
import com.finops.auth.repository.AppUserRepository;
import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.common.exception.ResourceNotFoundException;
import com.finops.common.filter.CorrelationIdFilter;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import com.finops.reconciliation.dto.DiscrepancyResponse;
import com.finops.reconciliation.dto.ResolveDiscrepancyRequest;
import com.finops.reconciliation.entity.ReconciliationDiscrepancy;
import com.finops.reconciliation.repository.ReconciliationDiscrepancyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Application service for inspecting quarantined CSV reconciliation discrepancies
 * and recording analyst resolution decisions with SOX audit event publishing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DiscrepancyResolutionService {

    private static final String ERROR_ALREADY_RESOLVED = "DISCREPANCY_ALREADY_RESOLVED";
    private static final String ACTION_DISCREPANCY_RESOLVED = "DISCREPANCY_RESOLVED";
    private static final String RESOURCE_TYPE_DISCREPANCY = "DISCREPANCY";

    private final ReconciliationDiscrepancyRepository discrepancyRepository;
    private final IngestionBatchRepository ingestionBatchRepository;
    private final AppUserRepository appUserRepository;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Retrieves a paginated list of discrepancies belonging to the given batch UUID,
     * optionally filtered by resolution status.
     */
    @Transactional(readOnly = true)
    public Page<DiscrepancyResponse> getDiscrepanciesForBatch(
            UUID batchUuid,
            @Nullable Boolean resolved,
            Pageable pageable) {

        IngestionBatch batch = ingestionBatchRepository.findByBatchUuid(batchUuid)
                .orElseThrow(() -> {
                    log.warn("Discrepancy lookup failed: batchUuid={} not found", batchUuid);
                    return new ResourceNotFoundException("Ingestion batch not found: " + batchUuid);
                });

        Page<ReconciliationDiscrepancy> page = resolved == null
                ? discrepancyRepository.findByBatchBatchUuid(batch.getBatchUuid(), pageable)
                : discrepancyRepository.findByBatchBatchUuidAndResolved(batch.getBatchUuid(), resolved, pageable);

        log.debug("Fetched {} discrepancy row(s) (totalElements={}) for batchUuid={}, resolvedFilter={}",
                page.getNumberOfElements(), page.getTotalElements(), batchUuid, resolved);

        return page.map(DiscrepancyResponse::from);
    }

    /**
     * Marks a quarantined discrepancy as resolved by the authenticated analyst,
     * recording audit timestamp and resolution note and publishing an {@link AuditEvent}.
     */
    @Transactional
    public DiscrepancyResponse resolveDiscrepancy(
            Long discrepancyId,
            ResolveDiscrepancyRequest request,
            String resolverUsername,
            @Nullable String ipAddress) {

        log.debug("Resolving discrepancy id={} by user={}", discrepancyId, resolverUsername);

        ReconciliationDiscrepancy discrepancy = discrepancyRepository.findById(discrepancyId)
                .orElseThrow(() -> {
                    log.warn("Discrepancy resolution failed: id={} not found", discrepancyId);
                    return new ResourceNotFoundException("Reconciliation discrepancy not found: " + discrepancyId);
                });

        if (discrepancy.isResolved()) {
            log.warn("Rejected duplicate resolution attempt for discrepancy id={} (already resolved at {})",
                    discrepancyId, discrepancy.getResolvedAt());
            throw new BusinessRuleViolationException(
                    ERROR_ALREADY_RESOLVED,
                    "Discrepancy " + discrepancyId + " has already been resolved."
            );
        }

        AppUser resolver = appUserRepository.findByUsername(resolverUsername)
                .orElseThrow(() -> {
                    log.warn("Discrepancy resolution failed: authenticated user={} not found", resolverUsername);
                    return new ResourceNotFoundException("Authenticated user not found: " + resolverUsername);
                });

        discrepancy.setResolved(true);
        discrepancy.setResolvedByUser(resolver);
        discrepancy.setResolvedAt(Instant.now());
        discrepancy.setResolutionNote(request.resolutionNote().trim());

        ReconciliationDiscrepancy saved = discrepancyRepository.save(discrepancy);
        DiscrepancyResponse response = DiscrepancyResponse.from(saved);

        AuditEvent auditEvent = AuditEvent.of(
                resolver.getId(),
                resolveCorrelationId(),
                ACTION_DISCREPANCY_RESOLVED,
                RESOURCE_TYPE_DISCREPANCY,
                String.valueOf(saved.getId()),
                200,
                ipAddress
        );
        eventPublisher.publishEvent(auditEvent);

        log.info("Resolved discrepancy id={} (batchUuid={}, rowNumber={}, resolvedBy={})",
                saved.getId(), response.batchUuid(), saved.getRowNumber(), resolver.getUsername());

        return response;
    }

    private UUID resolveCorrelationId() {
        String raw = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (raw != null && !raw.isBlank()) {
            try {
                return UUID.fromString(raw.trim());
            } catch (IllegalArgumentException ex) {
                log.debug("Invalid correlationId='{}' in MDC; generating fallback UUID", raw);
            }
        }
        return UUID.randomUUID();
    }
}
