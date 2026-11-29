package com.finops.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Stage 2 authentication request containing a 6-digit TOTP one-time password.
 */
public record VerifyOtpRequest(
        @NotBlank(message = "OTP code is required")
        @Pattern(regexp = "^\\d{6}$", message = "OTP code must be a 6-digit number")
        String otpCode
) {
}
