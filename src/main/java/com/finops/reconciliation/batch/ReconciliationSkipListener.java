package com.finops.reconciliation.batch;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.common.exception.ResourceNotFoundException;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import com.finops.reconciliation.dto.SettlementCsvRow;
import com.finops.reconciliation.entity.ReconciliationDiscrepancy;
import com.finops.reconciliation.repository.ReconciliationDiscrepancyRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.SkipListener;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.StepExecutionListener;
import org.springframework.batch.core.scope.context.StepContext;
import org.springframework.batch.core.scope.context.StepSynchronizationManager;
import org.springframework.batch.item.file.FlatFileParseException;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Spring Batch {@link SkipListener} that quarantines malformed CSV rows, financial validation failures,
 * and write-phase errors into {@code reconciliation_discrepancies} using an isolated
 * {@code PROPAGATION_REQUIRES_NEW} transaction so discrepancy records survive chunk rollbacks.
 */
@Slf4j
@Component
public class ReconciliationSkipListener
        implements SkipListener<SettlementCsvRow, EnrichedSettlementBundle>, StepExecutionListener {

    private static final int MAX_ERROR_CODE_LENGTH = 50;
    private static final String ERROR_CSV_PARSE = "CSV_PARSE_ERROR";
    private static final String ERROR_CSV_READ = "CSV_READ_ERROR";
    private static final String ERROR_PROCESSING = "PROCESSING_ERROR";
    private static final String ERROR_WRITE = "WRITE_ERROR";

    private final ReconciliationDiscrepancyRepository discrepancyRepository;
    private final IngestionBatchRepository ingestionBatchRepository;
    private final TransactionTemplate requiresNewTxTemplate;
    private final ThreadLocal<JobParameters> stepJobParameters = new ThreadLocal<>();

    public ReconciliationSkipListener(
            ReconciliationDiscrepancyRepository discrepancyRepository,
            IngestionBatchRepository ingestionBatchRepository,
            PlatformTransactionManager transactionManager) {
        this.discrepancyRepository = discrepancyRepository;
        this.ingestionBatchRepository = ingestionBatchRepository;
        this.requiresNewTxTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public void beforeStep(StepExecution stepExecution) {
        if (stepExecution != null) {
            stepJobParameters.set(stepExecution.getJobParameters());
            log.debug("ReconciliationSkipListener bound step '{}' (jobExecutionId={})",
                    stepExecution.getStepName(), stepExecution.getJobExecutionId());
        }
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        stepJobParameters.remove();
        return null;
    }

    @Override
    public void onSkipInRead(Throwable t) {
        int rowNumber = 1;
        String rawCsvLine = "<unavailable during read skip>";
        String errorCode = ERROR_CSV_READ;
        String errorReason = extractErrorReason(t, "Failed to read CSV line.");

        if (t instanceof FlatFileParseException parseEx) {
            rowNumber = Math.max(1, parseEx.getLineNumber());
            rawCsvLine = normalizeRawLine(parseEx.getInput(), "UNPARSEABLE_CSV_ROW_" + rowNumber);
            errorCode = ERROR_CSV_PARSE;
            errorReason = normalizeText(parseEx.getMessage(), "Malformed CSV record at line " + rowNumber);
        } else {
            errorCode = extractErrorCode(t, ERROR_CSV_READ);
        }

        log.warn("Quarantining READ skip at rowNumber={}, errorCode={}, reason={}",
                rowNumber, errorCode, errorReason);
        persistDiscrepancy(rowNumber, rawCsvLine, errorCode, errorReason);
    }

    @Override
    public void onSkipInProcess(SettlementCsvRow item, Throwable t) {
        int rowNumber = (item != null && item.rowNumber() > 0) ? item.rowNumber() : 1;
        String rawCsvLine = normalizeRawLine(
                item != null ? item.rawCsvLine() : null,
                buildFallbackCsvLine(item, rowNumber)
        );
        String errorCode = extractErrorCode(t, ERROR_PROCESSING);
        String errorReason = extractErrorReason(t, "Business validation rule failed during processing.");

        log.warn("Quarantining PROCESS skip at rowNumber={}, errorCode={}, reason={}",
                rowNumber, errorCode, errorReason);
        persistDiscrepancy(rowNumber, rawCsvLine, errorCode, errorReason);
    }

    @Override
    public void onSkipInWrite(EnrichedSettlementBundle item, Throwable t) {
        SettlementCsvRow sourceRow = item != null ? item.sourceRow() : null;
        int rowNumber = (sourceRow != null && sourceRow.rowNumber() > 0) ? sourceRow.rowNumber() : 1;
        String rawCsvLine = normalizeRawLine(
                sourceRow != null ? sourceRow.rawCsvLine() : null,
                buildFallbackCsvLine(sourceRow, rowNumber)
        );
        String errorCode = extractErrorCode(t, ERROR_WRITE);
        String errorReason = extractErrorReason(t, "Ledger write failed during batch commit.");

        log.warn("Quarantining WRITE skip at rowNumber={}, errorCode={}, reason={}",
                rowNumber, errorCode, errorReason);
        persistDiscrepancy(rowNumber, rawCsvLine, errorCode, errorReason);
    }

    private void persistDiscrepancy(int rowNumber, String rawCsvLine, String errorCode, String errorReason) {
        JobParameters params = resolveJobParameters();
        try {
            requiresNewTxTemplate.executeWithoutResult(status -> {
                IngestionBatch batch = resolveBatch(params);
                ReconciliationDiscrepancy discrepancy = ReconciliationDiscrepancy.builder()
                        .batch(batch)
                        .rowNumber(Math.max(1, rowNumber))
                        .rawCsvLine(rawCsvLine)
                        .errorCode(truncateErrorCode(errorCode))
                        .errorReason(errorReason)
                        .resolved(false)
                        .build();

                ReconciliationDiscrepancy saved = discrepancyRepository.save(discrepancy);
                log.info("Persisted discrepancy id={}, batchUuid={}, rowNumber={}, errorCode={}",
                        saved.getId(), batch.getBatchUuid(), saved.getRowNumber(), saved.getErrorCode());
            });
        } catch (Exception ex) {
            log.error("Failed to persist ReconciliationDiscrepancy at rowNumber={}, errorCode={}: {}",
                    rowNumber, errorCode, ex.getMessage(), ex);
            throw ex;
        }
    }

    private IngestionBatch resolveBatch(@Nullable JobParameters params) {
        if (params != null) {
            Long batchId = params.getLong("batchId");
            if (batchId != null && batchId > 0) {
                return ingestionBatchRepository.findById(batchId)
                        .orElseThrow(() -> new ResourceNotFoundException("Ingestion batch not found for id: " + batchId));
            }
            String batchUuidStr = params.getString("batchUuid");
            if (batchUuidStr != null && !batchUuidStr.isBlank()) {
                UUID batchUuid = UUID.fromString(batchUuidStr.trim());
                return ingestionBatchRepository.findByBatchUuid(batchUuid)
                        .orElseThrow(() -> new ResourceNotFoundException("Ingestion batch not found for uuid: " + batchUuid));
            }
        }
        throw new IllegalStateException("Active IngestionBatch job parameter is required to quarantine discrepancy.");
    }

    @Nullable
    private JobParameters resolveJobParameters() {
        StepContext context = StepSynchronizationManager.getContext();
        if (context != null && context.getStepExecution() != null) {
            return context.getStepExecution().getJobParameters();
        }
        return stepJobParameters.get();
    }

    private String extractErrorCode(@Nullable Throwable throwable, String fallbackCode) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessRuleViolationException brve) {
                String code = brve.getErrorCode();
                if (code != null && !code.isBlank()) {
                    return code.trim();
                }
            }
            if (cursor instanceof FlatFileParseException) {
                return ERROR_CSV_PARSE;
            }
            cursor = cursor.getCause();
        }
        return fallbackCode;
    }

    private String extractErrorReason(@Nullable Throwable throwable, String fallbackReason) {
        if (throwable == null) {
            return fallbackReason;
        }
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessRuleViolationException brve && brve.getMessage() != null
                    && !brve.getMessage().isBlank()) {
                return brve.getMessage().trim();
            }
            cursor = cursor.getCause();
        }
        String message = throwable.getMessage();
        if (message != null && !message.isBlank()) {
            return message.trim();
        }
        return throwable.getClass().getSimpleName() + ": " + fallbackReason;
    }

    private String truncateErrorCode(String errorCode) {
        String sanitized = normalizeText(errorCode, ERROR_PROCESSING);
        return sanitized.length() <= MAX_ERROR_CODE_LENGTH
                ? sanitized
                : sanitized.substring(0, MAX_ERROR_CODE_LENGTH);
    }

    private String normalizeRawLine(@Nullable String rawCsvLine, String fallback) {
        return (rawCsvLine != null && !rawCsvLine.isBlank()) ? rawCsvLine : fallback;
    }

    private String normalizeText(@Nullable String value, String fallback) {
        return (value != null && !value.isBlank()) ? value.trim() : fallback;
    }

    private String buildFallbackCsvLine(@Nullable SettlementCsvRow row, int rowNumber) {
        if (row == null) {
            return "UNAVAILABLE_CSV_ROW_" + rowNumber;
        }
        return String.join(",",
                safeString(row.clientCode()),
                safeString(row.invoiceNumber()),
                safeString(row.skuCode()),
                safeString(row.transactionRef()),
                row.amountPaid() != null ? row.amountPaid().toPlainString() : ""
        );
    }

    private String safeString(@Nullable String value) {
        return value != null ? value : "";
    }
}
