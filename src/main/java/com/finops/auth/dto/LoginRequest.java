package com.finops.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Stage 1 authentication request containing username and password.
 */
public record LoginRequest(
        @NotBlank(message = "Username is required")
        String username,

        @NotBlank(message = "Password is required")
        String password
) {
}
