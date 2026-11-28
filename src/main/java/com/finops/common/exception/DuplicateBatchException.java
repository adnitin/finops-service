package com.finops.common.exception;

/**
 * Thrown when an uploaded CSV batch duplicates an existing batch (e.g., matching SHA-256 checksum).
 */
public class DuplicateBatchException extends RuntimeException {

    public DuplicateBatchException(String message) {
        super(message);
    }

    public DuplicateBatchException(String message, Throwable cause) {
        super(message, cause);
    }
}
