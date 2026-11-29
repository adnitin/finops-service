package com.finops.reconciliation.controller;

import com.finops.reconciliation.dto.DiscrepancyResponse;
import com.finops.reconciliation.dto.ResolveDiscrepancyRequest;
import com.finops.reconciliation.service.DiscrepancyResolutionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * REST controller exposing endpoints to query quarantined CSV discrepancies per batch
 * and resolve individual discrepancies with SOX analyst accountability.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DiscrepancyController {

    private final DiscrepancyResolutionService discrepancyResolutionService;

    @GetMapping("/batches/{batchUuid}/discrepancies")
    @PreAuthorize("hasAnyRole('FINANCE_ANALYST', 'AUDITOR')")
    public ResponseEntity<Page<DiscrepancyResponse>> getBatchDiscrepancies(
            @PathVariable UUID batchUuid,
            @RequestParam(value = "resolved", required = false) Boolean resolved,
            @PageableDefault(size = 20, sort = "rowNumber", direction = Sort.Direction.ASC) Pageable pageable,
            Authentication authentication) {

        String username = authentication != null ? authentication.getName() : "unknown";
        log.debug("GET /api/v1/batches/{}/discrepancies requested by user={}, resolved={}, page={}, size={}",
                batchUuid, username, resolved, pageable.getPageNumber(), pageable.getPageSize());

        Page<DiscrepancyResponse> page =
                discrepancyResolutionService.getDiscrepanciesForBatch(batchUuid, resolved, pageable);
        return ResponseEntity.ok(page);
    }

    @PatchMapping("/discrepancies/{id}/resolve")
    @PreAuthorize("hasRole('FINANCE_ANALYST')")
    public ResponseEntity<DiscrepancyResponse> resolveDiscrepancy(
            @PathVariable Long id,
            @Valid @RequestBody ResolveDiscrepancyRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        String username = authentication.getName();
        String clientIp = extractClientIp(httpRequest);
        log.info("PATCH /api/v1/discrepancies/{}/resolve requested by user={}, ip={}",
                id, username, clientIp);

        DiscrepancyResponse response =
                discrepancyResolutionService.resolveDiscrepancy(id, request, username, clientIp);
        return ResponseEntity.ok(response);
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
