package com.finops.ingestion.service;

import com.finops.auth.entity.AppUser;
import com.finops.auth.repository.AppUserRepository;
import com.finops.common.config.MdcTaskDecorator;
import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.common.exception.DuplicateBatchException;
import com.finops.common.exception.ResourceNotFoundException;
import com.finops.common.filter.CorrelationIdFilter;
import com.finops.ingestion.entity.BatchStatus;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import com.finops.ingestion.storage.StorageService;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Orchestrates CSV batch ingestion: file validation, SHA-256 duplicate detection (409),
 * file staging via {@link StorageService}, persistence in {@code ingestion_batches},
 * and asynchronous Spring Batch {@link Job} execution via {@link JobLauncher}.
 */
@Slf4j
@Service
public class BatchIngestionService {

    private static final String ERROR_INVALID_CSV = "INVALID_CSV_FILE";
    private static final int MAX_FILENAME_LENGTH = 255;
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "text/csv",
            "application/csv",
            "application/vnd.ms-excel",
            "text/plain",
            "application/octet-stream"
    );

    private final IngestionBatchRepository ingestionBatchRepository;
    private final AppUserRepository appUserRepository;
    private final StorageService storageService;
    private final JobLauncher jobLauncher;
    private final Job reconciliationJob;
    private final TaskExecutor taskExecutor;

    public BatchIngestionService(
            IngestionBatchRepository ingestionBatchRepository,
            AppUserRepository appUserRepository,
            StorageService storageService,
            JobLauncher jobLauncher,
            @Nullable Job reconciliationJob) {
        this(ingestionBatchRepository, appUserRepository, storageService, jobLauncher, reconciliationJob, null);
    }

    @Autowired
    public BatchIngestionService(
            IngestionBatchRepository ingestionBatchRepository,
            AppUserRepository appUserRepository,
            StorageService storageService,
            JobLauncher jobLauncher,
            @Nullable Job reconciliationJob,
            @Qualifier("applicationTaskExecutor") @Nullable TaskExecutor taskExecutor) {
        this.ingestionBatchRepository = ingestionBatchRepository;
        this.appUserRepository = appUserRepository;
        this.storageService = storageService;
        this.jobLauncher = jobLauncher;
        this.reconciliationJob = reconciliationJob;
        this.taskExecutor = taskExecutor;
    }

    /**
     * Validates an uploaded CSV file, enforces SHA-256 idempotency, stages it,
     * persists an {@link IngestionBatch} record, and launches the Spring Batch job asynchronously.
     *
     * @param file     uploaded multipart CSV file
     * @param username authenticated uploader's username
     * @return persisted {@link IngestionBatch} in {@link BatchStatus#PROCESSING} state
     */
    @Transactional
    public IngestionBatch ingestCsv(MultipartFile file, String username) {
        String safeFileName = validateCsvFile(file);
        byte[] fileBytes = readBytes(file);
        validateCsvContentNotBlank(fileBytes, safeFileName);

        String fileSha256 = computeSha256Hex(fileBytes);
        log.debug("Computed SHA-256={} for upload fileName={} by user={}", fileSha256, safeFileName, username);

        ingestionBatchRepository.findByFileSha256(fileSha256).ifPresent(existing -> {
            log.warn("Duplicate CSV upload rejected: fileSha256={} matches existing batchUuid={}",
                    fileSha256, existing.getBatchUuid());
            throw new DuplicateBatchException(
                    "Duplicate batch detected: file with SHA-256 '" + fileSha256
                            + "' was already uploaded as batch " + existing.getBatchUuid()
            );
        });

        AppUser uploader = appUserRepository.findByUsername(username)
                .orElseThrow(() -> {
                    log.warn("Batch upload rejected: uploader username={} not found", username);
                    return new ResourceNotFoundException("Authenticated user not found: " + username);
                });

        UUID batchUuid = UUID.randomUUID();
        String stagedRelativePath = batchUuid + "/" + safeFileName;
        Path stagedPath = storageService.store(stagedRelativePath, new ByteArrayInputStream(fileBytes));

        IngestionBatch batch = IngestionBatch.builder()
                .batchUuid(batchUuid)
                .fileName(safeFileName)
                .fileSha256(fileSha256)
                .uploadedByUser(uploader)
                .status(BatchStatus.PROCESSING)
                .totalRows(0)
                .reconciledRows(0)
                .quarantinedRows(0)
                .build();

        IngestionBatch savedBatch;
        try {
            savedBatch = ingestionBatchRepository.save(batch);
        } catch (DataIntegrityViolationException ex) {
            log.warn("Concurrent duplicate CSV upload detected during insert for sha256={}", fileSha256);
            cleanupStagedFileQuietly(stagedRelativePath);
            throw new DuplicateBatchException(
                    "Duplicate batch detected: file with SHA-256 '" + fileSha256 + "' was already uploaded.",
                    ex
            );
        }

        log.info("Persisted ingestion batch id={}, batchUuid={}, fileName={}, stagedPath={}, status={}",
                savedBatch.getId(), savedBatch.getBatchUuid(), savedBatch.getFileName(),
                stagedPath, savedBatch.getStatus());

        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        scheduleAsyncJobLaunch(savedBatch.getId(), savedBatch.getBatchUuid(), stagedPath, stagedRelativePath,
                fileSha256, correlationId);

        return savedBatch;
    }

    private void scheduleAsyncJobLaunch(
            Long batchId,
            UUID batchUuid,
            Path stagedPath,
            String stagedRelativePath,
            String fileSha256,
            String correlationId) {

        Runnable launchTask = () -> launchBatchJob(
                batchId, batchUuid, stagedPath, stagedRelativePath, fileSha256, correlationId);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            log.debug("Deferring async batch job launch for batchUuid={} until transaction commit", batchUuid);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchAsync(launchTask, batchUuid);
                }
            });
        } else {
            dispatchAsync(launchTask, batchUuid);
        }
    }

    private void dispatchAsync(Runnable launchTask, UUID batchUuid) {
        log.debug("Dispatching async Spring Batch job execution for batchUuid={}", batchUuid);
        if (taskExecutor != null) {
            taskExecutor.execute(launchTask);
        } else {
            Runnable decorated = new MdcTaskDecorator().decorate(launchTask);
            CompletableFuture.runAsync(decorated);
        }
    }

    protected void launchBatchJob(
            Long batchId,
            UUID batchUuid,
            Path stagedPath,
            String stagedRelativePath,
            String fileSha256,
            String correlationId) {

        if (reconciliationJob == null) {
            log.error("Cannot launch batch job for batchUuid={}: no Spring Batch Job bean is configured", batchUuid);
            markBatchFailed(batchId, batchUuid);
            return;
        }

        try {
            JobParametersBuilder paramsBuilder = new JobParametersBuilder()
                    .addLong("batchId", batchId)
                    .addString("batchUuid", batchUuid.toString())
                    .addString("stagedPath", stagedPath.toString())
                    .addString("stagedRelativePath", stagedRelativePath)
                    .addString("fileSha256", fileSha256);

            if (correlationId != null && !correlationId.isBlank()) {
                paramsBuilder.addString("correlationId", correlationId);
            }

            JobParameters jobParameters = paramsBuilder.toJobParameters();
            log.info("Launching Spring Batch job '{}' for batchId={}, batchUuid={}",
                    reconciliationJob.getName(), batchId, batchUuid);

            JobExecution execution = jobLauncher.run(reconciliationJob, jobParameters);
            log.info("Spring Batch job '{}' launched for batchUuid={} (jobExecutionId={}, status={})",
                    reconciliationJob.getName(), batchUuid, execution.getId(), execution.getStatus());
        } catch (Exception ex) {
            log.error("Failed to launch Spring Batch job for batchId={}, batchUuid={}: {}",
                    batchId, batchUuid, ex.getMessage(), ex);
            markBatchFailed(batchId, batchUuid);
        }
    }

    private void markBatchFailed(Long batchId, UUID batchUuid) {
        try {
            ingestionBatchRepository.findById(batchId).ifPresent(batch -> {
                batch.setStatus(BatchStatus.FAILED);
                ingestionBatchRepository.save(batch);
                log.warn("Marked ingestion batch id={}, batchUuid={} as FAILED", batchId, batchUuid);
            });
        } catch (Exception ex) {
            log.error("Failed to mark batchUuid={} as FAILED after job launch error: {}",
                    batchUuid, ex.getMessage(), ex);
        }
    }

    private String validateCsvFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            log.warn("Rejected CSV upload: file is null or empty");
            throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Uploaded CSV file must not be empty.");
        }

        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            log.warn("Rejected CSV upload: original filename is missing");
            throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Uploaded file must have a valid .csv filename.");
        }

        String baseName = Path.of(originalFilename.replace('\\', '/')).getFileName().toString().trim();
        if (baseName.isBlank() || baseName.contains("..") || baseName.length() > MAX_FILENAME_LENGTH) {
            log.warn("Rejected CSV upload: invalid filename '{}'", originalFilename);
            throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Invalid CSV filename: " + originalFilename);
        }

        if (!baseName.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            log.warn("Rejected CSV upload: unsupported extension for filename '{}'", baseName);
            throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Only .csv files are supported.");
        }

        String contentType = file.getContentType();
        if (contentType != null && !contentType.isBlank()) {
            String normalizedContentType = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED_CONTENT_TYPES.contains(normalizedContentType)) {
                log.warn("Rejected CSV upload: unsupported contentType='{}' for filename='{}'",
                        contentType, baseName);
                throw new BusinessRuleViolationException(
                        ERROR_INVALID_CSV,
                        "Unsupported content type '" + contentType + "' for CSV upload."
                );
            }
        }

        return baseName;
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length == 0) {
                throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Uploaded CSV file must not be empty.");
            }
            return bytes;
        } catch (IOException e) {
            log.error("Failed to read uploaded CSV file bytes: {}", e.getMessage());
            throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Unable to read uploaded CSV file.", e);
        }
    }

    private void validateCsvContentNotBlank(byte[] fileBytes, String fileName) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(fileBytes), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.isBlank()) {
                log.warn("Rejected CSV upload '{}': blank or missing CSV header line", fileName);
                throw new BusinessRuleViolationException(
                        ERROR_INVALID_CSV,
                        "CSV file must contain a non-empty header row."
                );
            }
        } catch (IOException e) {
            throw new BusinessRuleViolationException(ERROR_INVALID_CSV, "Unable to parse uploaded CSV content.", e);
        }
    }

    private String computeSha256Hex(byte[] fileBytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(fileBytes);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private void cleanupStagedFileQuietly(String stagedRelativePath) {
        try {
            storageService.delete(stagedRelativePath);
        } catch (Exception ex) {
            log.warn("Failed to clean up staged file {} after duplicate error: {}",
                    stagedRelativePath, ex.getMessage());
        }
    }
}
