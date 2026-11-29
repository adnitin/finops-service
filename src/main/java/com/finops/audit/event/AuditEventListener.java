package com.finops.audit.event;

import com.finops.audit.entity.AuditLog;
import com.finops.audit.repository.AuditLogRepository;
import com.finops.auth.entity.AppUser;
import com.finops.auth.repository.AppUserRepository;
import com.finops.common.filter.CorrelationIdFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.event.EventListener;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Asynchronous Spring event listener that persists {@link AuditEvent} records into
 * the {@code audit_logs} table inside an isolated {@code REQUIRES_NEW} transaction.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditEventListener {

    private static final int MAX_ACTION_LENGTH = 80;
    private static final int MAX_RESOURCE_TYPE_LENGTH = 50;
    private static final int MAX_RESOURCE_ID_LENGTH = 100;
    private static final int MAX_IP_ADDRESS_LENGTH = 45;

    private final AuditLogRepository auditLogRepository;
    private final AppUserRepository appUserRepository;

    @Async("applicationTaskExecutor")
    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handleAuditEvent(AuditEvent event) {
        if (event == null) {
            log.warn("Ignoring null AuditEvent");
            return;
        }

        UUID correlationId = resolveCorrelationId(event.correlationId());
        String action = normalizeRequired(event.action(), "UNKNOWN_ACTION", MAX_ACTION_LENGTH);
        String resourceType = normalizeRequired(event.resourceType(), "SYSTEM", MAX_RESOURCE_TYPE_LENGTH);
        String resourceId = normalizeOptional(event.resourceId(), MAX_RESOURCE_ID_LENGTH);
        String ipAddress = normalizeOptional(event.ipAddress(), MAX_IP_ADDRESS_LENGTH);

        log.debug("Handling async AuditEvent action={}, resourceType={}, resourceId={}, actorUserId={}, correlationId={}",
                action, resourceType, resourceId, event.actorUserId(), correlationId);

        AppUser actorUser = resolveActorUser(event.actorUserId());

        AuditLog auditLog = AuditLog.builder()
                .actorUser(actorUser)
                .correlationId(correlationId)
                .action(action)
                .resourceType(resourceType)
                .resourceId(resourceId)
                .statusCode(event.statusCode())
                .ipAddress(ipAddress)
                .createdAt(event.occurredAt() != null ? event.occurredAt() : Instant.now())
                .build();

        try {
            AuditLog saved = auditLogRepository.save(auditLog);
            log.info("Persisted AuditLog id={}, action={}, resourceType={}, resourceId={}, statusCode={}, correlationId={}",
                    saved.getId(), saved.getAction(), saved.getResourceType(),
                    saved.getResourceId(), saved.getStatusCode(), saved.getCorrelationId());
        } catch (Exception ex) {
            log.error("Failed to persist AuditLog for action={}, resourceType={}, resourceId={}, correlationId={}: {}",
                    action, resourceType, resourceId, correlationId, ex.getMessage(), ex);
            throw ex;
        }
    }

    @Nullable
    private AppUser resolveActorUser(@Nullable Long actorUserId) {
        if (actorUserId == null) {
            return null;
        }
        return appUserRepository.findById(actorUserId)
                .orElseGet(() -> {
                    log.warn("Actor user id={} not found while persisting AuditLog; storing null actorUser",
                            actorUserId);
                    return null;
                });
    }

    private UUID resolveCorrelationId(@Nullable UUID eventCorrelationId) {
        if (eventCorrelationId != null) {
            return eventCorrelationId;
        }
        String mdcValue = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (mdcValue != null && !mdcValue.isBlank()) {
            try {
                return UUID.fromString(mdcValue.trim());
            } catch (IllegalArgumentException ex) {
                log.debug("Invalid MDC correlationId='{}'; generating fallback UUID for AuditLog", mdcValue);
            }
        }
        return UUID.randomUUID();
    }

    private String normalizeRequired(@Nullable String value, String fallback, int maxLength) {
        String resolved = (value != null && !value.isBlank()) ? value.trim() : fallback;
        return resolved.length() <= maxLength ? resolved : resolved.substring(0, maxLength);
    }

    @Nullable
    private String normalizeOptional(@Nullable String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
