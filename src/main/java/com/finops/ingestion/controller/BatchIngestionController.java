package com.finops.ingestion.controller;

import com.finops.common.exception.ResourceNotFoundException;
import com.finops.ingestion.dto.BatchStatusResponse;
import com.finops.ingestion.dto.BatchUploadResponse;
import com.finops.ingestion.entity.IngestionBatch;
import com.finops.ingestion.repository.IngestionBatchRepository;
import com.finops.ingestion.service.BatchIngestionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

/**
 * REST controller for uploading CSV reconciliation batches and polling batch processing status.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchIngestionController {

    private final BatchIngestionService batchIngestionService;
    private final IngestionBatchRepository ingestionBatchRepository;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('FINANCE_ANALYST')")
    public ResponseEntity<BatchUploadResponse> uploadBatch(
            @RequestParam("file") MultipartFile file,
            Authentication authentication) {

        String username = authentication.getName();
        String originalFilename = file != null ? file.getOriginalFilename() : null;
        log.info("POST /api/v1/batches/upload requested by user={}, fileName={}", username, originalFilename);

        IngestionBatch batch = batchIngestionService.ingestCsv(file, username);
        log.info("Accepted batch upload batchUuid={}, status={} for user={}",
                batch.getBatchUuid(), batch.getStatus(), username);

        return ResponseEntity.accepted().body(BatchUploadResponse.from(batch));
    }

    @GetMapping("/{batchUuid}")
    @PreAuthorize("hasAnyRole('FINANCE_ANALYST', 'AUDITOR')")
    public ResponseEntity<BatchStatusResponse> getBatchStatus(
            @PathVariable UUID batchUuid,
            Authentication authentication) {

        String username = authentication != null ? authentication.getName() : "unknown";
        log.debug("GET /api/v1/batches/{} requested by user={}", batchUuid, username);

        IngestionBatch batch = ingestionBatchRepository.findByBatchUuid(batchUuid)
                .orElseThrow(() -> {
                    log.warn("Batch lookup failed: batchUuid={} not found", batchUuid);
                    return new ResourceNotFoundException("Ingestion batch not found: " + batchUuid);
                });

        log.debug("Returning status={} for batchUuid={}", batch.getStatus(), batchUuid);
        return ResponseEntity.ok(BatchStatusResponse.from(batch));
    }
}
