package com.finops.common.exception;

import com.finops.common.filter.CorrelationIdFilter;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Global REST exception handler returning RFC 7807 {@link ProblemDetail} responses
 * enriched with {@code correlationId} and {@code timestamp} properties.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final String PROPERTY_CORRELATION_ID = "correlationId";
    private static final String PROPERTY_TIMESTAMP = "timestamp";
    private static final String PROPERTY_ERRORS = "errors";
    private static final String PROPERTY_ERROR_CODE = "errorCode";
    private static final String PROPERTY_RETRY_AFTER_SECONDS = "retryAfterSeconds";

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpServletRequest request) {

        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(error.getField(),
                    error.getDefaultMessage() != null ? error.getDefaultMessage() : "Invalid value");
        }

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "Request validation failed for one or more fields.",
                request
        );
        problem.setProperty(PROPERTY_ERRORS, fieldErrors);

        log.warn("Validation failed on {} {} (fields={})",
                request.getMethod(), request.getRequestURI(), fieldErrors.keySet());
        return asProblemResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request) {

        Map<String, String> violations = new LinkedHashMap<>();
        for (ConstraintViolation<?> violation : ex.getConstraintViolations()) {
            String path = violation.getPropertyPath() != null
                    ? violation.getPropertyPath().toString()
                    : "parameter";
            violations.putIfAbsent(path, violation.getMessage());
        }

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "Constraint validation failed for one or more parameters.",
                request
        );
        problem.setProperty(PROPERTY_ERRORS, violations);

        log.warn("Constraint violation on {} {} (constraints={})",
                request.getMethod(), request.getRequestURI(), violations.keySet());
        return asProblemResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.BAD_REQUEST,
                "Malformed Request Body",
                "Request body is missing or contains invalid JSON.",
                request
        );

        log.warn("Unreadable HTTP message on {} {}: {}",
                request.getMethod(), request.getRequestURI(), ex.getMessage());
        return asProblemResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler({JwtException.class, AuthenticationException.class})
    public ResponseEntity<ProblemDetail> handleAuthenticationFailure(
            RuntimeException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.UNAUTHORIZED,
                "Unauthorized",
                "Authentication failed due to missing, invalid, or expired credentials.",
                request
        );

        log.warn("Authentication/JWT failure on {} {} ({}): {}",
                request.getMethod(), request.getRequestURI(), ex.getClass().getSimpleName(), ex.getMessage());
        return asProblemResponse(HttpStatus.UNAUTHORIZED, problem);
    }

    @ExceptionHandler(InvalidOtpException.class)
    public ResponseEntity<ProblemDetail> handleInvalidOtp(
            InvalidOtpException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.UNAUTHORIZED,
                "Invalid OTP",
                ex.getMessage(),
                request
        );

        log.warn("Invalid OTP attempt on {} {}: {}",
                request.getMethod(), request.getRequestURI(), ex.getMessage());
        return asProblemResponse(HttpStatus.UNAUTHORIZED, problem);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.FORBIDDEN,
                "Forbidden",
                "You do not have permission to access this resource.",
                request
        );

        log.warn("Access denied on {} {}: {}",
                request.getMethod(), request.getRequestURI(), ex.getMessage());
        return asProblemResponse(HttpStatus.FORBIDDEN, problem);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleResourceNotFound(
            ResourceNotFoundException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.NOT_FOUND,
                "Resource Not Found",
                ex.getMessage(),
                request
        );

        log.warn("Resource not found on {} {}: {}",
                request.getMethod(), request.getRequestURI(), ex.getMessage());
        return asProblemResponse(HttpStatus.NOT_FOUND, problem);
    }

    @ExceptionHandler(DuplicateBatchException.class)
    public ResponseEntity<ProblemDetail> handleDuplicateBatch(
            DuplicateBatchException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.CONFLICT,
                "Duplicate Batch",
                ex.getMessage(),
                request
        );

        log.warn("Duplicate batch rejected on {} {}: {}",
                request.getMethod(), request.getRequestURI(), ex.getMessage());
        return asProblemResponse(HttpStatus.CONFLICT, problem);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> handleMaxUploadSizeExceeded(
            MaxUploadSizeExceededException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "Payload Too Large",
                "Uploaded file exceeds the maximum allowed upload size.",
                request
        );

        log.warn("Upload size limit exceeded on {} {}: {}",
                request.getMethod(), request.getRequestURI(), ex.getMessage());
        return asProblemResponse(HttpStatus.PAYLOAD_TOO_LARGE, problem);
    }

    @ExceptionHandler(BusinessRuleViolationException.class)
    public ResponseEntity<ProblemDetail> handleBusinessRuleViolation(
            BusinessRuleViolationException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Business Rule Violation",
                ex.getMessage(),
                request
        );
        problem.setProperty(PROPERTY_ERROR_CODE, ex.getErrorCode());

        log.warn("Business rule violation on {} {} (errorCode={}): {}",
                request.getMethod(), request.getRequestURI(), ex.getErrorCode(), ex.getMessage());
        return asProblemResponse(HttpStatus.UNPROCESSABLE_ENTITY, problem);
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimitExceeded(
            RateLimitExceededException ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.TOO_MANY_REQUESTS,
                "Too Many Requests",
                ex.getMessage(),
                request
        );
        problem.setProperty(PROPERTY_RETRY_AFTER_SECONDS, ex.getRetryAfterSeconds());

        log.warn("Rate limit exceeded on {} {} (retryAfterSeconds={})",
                request.getMethod(), request.getRequestURI(), ex.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnhandledException(
            Exception ex,
            HttpServletRequest request) {

        ProblemDetail problem = buildProblemDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected internal error occurred. Reference the correlationId for support.",
                request
        );

        log.error("Unhandled exception on {} {} (correlationId={})",
                request.getMethod(), request.getRequestURI(),
                problem.getProperties() != null ? problem.getProperties().get(PROPERTY_CORRELATION_ID) : "N/A",
                ex);
        return asProblemResponse(HttpStatus.INTERNAL_SERVER_ERROR, problem);
    }

    private ProblemDetail buildProblemDetail(
            HttpStatus status,
            String title,
            String detail,
            HttpServletRequest request) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        if (request != null && request.getRequestURI() != null && !request.getRequestURI().isBlank()) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        problem.setProperty(PROPERTY_CORRELATION_ID, resolveCorrelationId(request));
        problem.setProperty(PROPERTY_TIMESTAMP, Instant.now().toString());
        return problem;
    }

    private ResponseEntity<ProblemDetail> asProblemResponse(HttpStatus status, ProblemDetail problem) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    private String resolveCorrelationId(HttpServletRequest request) {
        String mdcCorrelationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (mdcCorrelationId != null && !mdcCorrelationId.isBlank()) {
            return mdcCorrelationId;
        }
        if (request != null) {
            String headerCorrelationId = request.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
            if (headerCorrelationId != null && !headerCorrelationId.isBlank()) {
                return headerCorrelationId.trim();
            }
        }
        return UUID.randomUUID().toString();
    }
}
