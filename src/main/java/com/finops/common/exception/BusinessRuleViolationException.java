package com.finops.common.exception;

import lombok.Getter;

/**
 * Thrown when a domain or financial reconciliation business rule is violated.
 */
@Getter
public class BusinessRuleViolationException extends RuntimeException {

    private static final String DEFAULT_ERROR_CODE = "BUSINESS_RULE_VIOLATION";

    private final String errorCode;

    public BusinessRuleViolationException(String message) {
        this(DEFAULT_ERROR_CODE, message);
    }

    public BusinessRuleViolationException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public BusinessRuleViolationException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }
}
