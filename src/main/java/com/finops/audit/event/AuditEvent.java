package com.finops.audit.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable Spring application event representing an auditable SOX compliance action
 * published across services and Spring Batch listeners for persistence in {@code audit_logs}.
 */
public record AuditEvent(
        Long actorUserId,
        UUID correlationId,
        String action,
        String resourceType,
        String resourceId,
        int statusCode,
        String ipAddress,
        Instant occurredAt
) {

    public AuditEvent {
        if (occurredAt == null) {
            occurredAt = Instant.now();
        }
    }

    public static AuditEvent of(
            Long actorUserId,
            UUID correlationId,
            String action,
            String resourceType,
            String resourceId,
            int statusCode) {
        return new AuditEvent(
                actorUserId,
                correlationId,
                action,
                resourceType,
                resourceId,
                statusCode,
                null,
                Instant.now()
        );
    }

    public static AuditEvent of(
            Long actorUserId,
            UUID correlationId,
            String action,
            String resourceType,
            String resourceId,
            int statusCode,
            String ipAddress) {
        return new AuditEvent(
                actorUserId,
                correlationId,
                action,
                resourceType,
                resourceId,
                statusCode,
                ipAddress,
                Instant.now()
        );
    }
}
