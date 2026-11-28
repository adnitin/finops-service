package com.finops.common.exception;

/**
 * Thrown when TOTP/2FA verification fails due to an invalid or expired one-time password.
 */
public class InvalidOtpException extends RuntimeException {

    public InvalidOtpException(String message) {
        super(message);
    }

    public InvalidOtpException(String message, Throwable cause) {
        super(message, cause);
    }
}
