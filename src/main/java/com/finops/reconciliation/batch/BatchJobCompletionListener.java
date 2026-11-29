package com.finops.reconciliation.batch;

import com.finops.audit.event.AuditEvent;
import com.finops.common.filter.CorrelationIdFilter;
import com.finops.ingestion.entity.BatchStatus;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.StepExecution;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.UUID;

/**
 * Spring Batch {@link JobExecutionListener} that updates {@code ingestion_batches} row counts
 * and terminal status upon job completion, then publishes a SOX compliance {@link AuditEvent}.
 */
@Slf4j
@Component
public class BatchJobCompletionListener implements JobExecutionListener {

    private static final String ACTION_BATCH_COMPLETED = "BATCH_RECONCILIATION_COMPLETED";
    private static final String ACTION_BATCH_COMPLETED_WITH_ERRORS = "BATCH_RECONCILIATION_COMPLETED_WITH_ERRORS";
    private static final String ACTION_BATCH_FAILED = "BATCH_RECONCILIATION_FAILED";
    private static final String RESOURCE_TYPE_BATCH = "BATCH";

    private final IngestionBatchRepository ingestionBatchRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public BatchJobCompletionListener(
            IngestionBatchRepository ingestionBatchRepository,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager) {
        this.ingestionBatchRepository = ingestionBatchRepository;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public void beforeJob(JobExecution jobExecution) {
        if (jobExecution == null) {
            return;
        }
        JobParameters params = jobExecution.getJobParameters();
        Long batchId = params.getLong("batchId");
        String batchUuid = params.getString("batchUuid");
        log.info("Starting Spring Batch job '{}' (jobExecutionId={}, batchId={}, batchUuid={})",
                jobExecution.getJobInstance().getJobName(), jobExecution.getId(), batchId, batchUuid);
    }

    @Override
    public void afterJob(JobExecution jobExecution) {
        if (jobExecution == null) {
            return;
        }

        JobParameters params = jobExecution.getJobParameters();
        BatchMetrics metrics = aggregateMetrics(jobExecution.getStepExecutions());
        BatchStatus targetStatus = determineBatchStatus(jobExecution.getStatus(), metrics.quarantinedRows());

        AuditContext auditContext = transactionTemplate.execute(status -> {
            IngestionBatch batch = findBatch(params);
            if (batch == null) {
                log.error("Cannot finalize batch metrics after jobExecutionId={}: IngestionBatch not found for params(batchId={}, batchUuid={})",
                        jobExecution.getId(), params.getLong("batchId"), params.getString("batchUuid"));
                return null;
            }

            batch.setTotalRows(metrics.totalRows());
            batch.setReconciledRows(metrics.reconciledRows());
            batch.setQuarantinedRows(metrics.quarantinedRows());
            batch.setStatus(targetStatus);

            IngestionBatch savedBatch = ingestionBatchRepository.save(batch);
            Long actorUserId = savedBatch.getUploadedByUser() != null
                    ? savedBatch.getUploadedByUser().getId()
                    : null;

            log.info("Updated ingestion batch batchUuid={} -> status={}, totalRows={}, reconciledRows={}, quarantinedRows={}",
                    savedBatch.getBatchUuid(), savedBatch.getStatus(), savedBatch.getTotalRows(),
                    savedBatch.getReconciledRows(), savedBatch.getQuarantinedRows());

            return new AuditContext(actorUserId, savedBatch.getBatchUuid(), targetStatus);
        });

        if (auditContext != null) {
            AuditEvent auditEvent = buildAuditEvent(auditContext, params);
            eventPublisher.publishEvent(auditEvent);
            log.info("Published AuditEvent action={} resourceType={} resourceId={} statusCode={} correlationId={}",
                    auditEvent.action(), auditEvent.resourceType(), auditEvent.resourceId(),
                    auditEvent.statusCode(), auditEvent.correlationId());
        }
    }

    private BatchMetrics aggregateMetrics(Collection<StepExecution> stepExecutions) {
        long writeCount = 0;
        long skipCount = 0;
        long readAndReadSkipCount = 0;

        if (stepExecutions != null) {
            for (StepExecution stepExecution : stepExecutions) {
                writeCount += stepExecution.getWriteCount();
                skipCount += stepExecution.getSkipCount();
                readAndReadSkipCount += stepExecution.getReadCount() + stepExecution.getReadSkipCount();
            }
        }

        int reconciledRows = Math.toIntExact(Math.max(0L, writeCount));
        int quarantinedRows = Math.toIntExact(Math.max(0L, skipCount));
        int totalRows = Math.max(
                reconciledRows + quarantinedRows,
                Math.toIntExact(Math.max(0L, readAndReadSkipCount))
        );
        return new BatchMetrics(totalRows, reconciledRows, quarantinedRows);
    }

    private BatchStatus determineBatchStatus(
            org.springframework.batch.core.BatchStatus jobStatus,
            int quarantinedRows) {

        if (jobStatus == org.springframework.batch.core.BatchStatus.FAILED
                || jobStatus == org.springframework.batch.core.BatchStatus.STOPPED
                || jobStatus == org.springframework.batch.core.BatchStatus.ABANDONED
                || jobStatus == org.springframework.batch.core.BatchStatus.UNKNOWN) {
            return BatchStatus.FAILED;
        }
        if (quarantinedRows > 0) {
            return BatchStatus.COMPLETED_WITH_ERRORS;
        }
        return BatchStatus.COMPLETED;
    }

    @Nullable
    private IngestionBatch findBatch(JobParameters params) {
        if (params == null) {
            return null;
        }
        Long batchId = params.getLong("batchId");
        if (batchId != null && batchId > 0) {
            return ingestionBatchRepository.findById(batchId).orElse(null);
        }
        String batchUuidStr = params.getString("batchUuid");
        if (batchUuidStr != null && !batchUuidStr.isBlank()) {
            return ingestionBatchRepository.findByBatchUuid(UUID.fromString(batchUuidStr.trim())).orElse(null);
        }
        return null;
    }

    private AuditEvent buildAuditEvent(AuditContext context, JobParameters params) {
        UUID correlationId = resolveCorrelationId(params, context.batchUuid());
        String action;
        int statusCode;

        switch (context.batchStatus()) {
            case FAILED -> {
                action = ACTION_BATCH_FAILED;
                statusCode = 500;
            }
            case COMPLETED_WITH_ERRORS -> {
                action = ACTION_BATCH_COMPLETED_WITH_ERRORS;
                statusCode = 207;
            }
            default -> {
                action = ACTION_BATCH_COMPLETED;
                statusCode = 200;
            }
        }

        return AuditEvent.of(
                context.actorUserId(),
                correlationId,
                action,
                RESOURCE_TYPE_BATCH,
                context.batchUuid().toString(),
                statusCode
        );
    }

    private UUID resolveCorrelationId(@Nullable JobParameters params, UUID fallbackBatchUuid) {
        String rawCorrelationId = params != null ? params.getString("correlationId") : null;
        if (rawCorrelationId == null || rawCorrelationId.isBlank()) {
            rawCorrelationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        }
        if (rawCorrelationId != null && !rawCorrelationId.isBlank()) {
            try {
                return UUID.fromString(rawCorrelationId.trim());
            } catch (IllegalArgumentException ex) {
                log.debug("Invalid UUID correlationId='{}'; falling back to batchUuid={}",
                        rawCorrelationId, fallbackBatchUuid);
            }
        }
        return fallbackBatchUuid != null ? fallbackBatchUuid : UUID.randomUUID();
    }

    private record BatchMetrics(int totalRows, int reconciledRows, int quarantinedRows) {
    }

    private record AuditContext(Long actorUserId, UUID batchUuid, BatchStatus batchStatus) {
    }
}
