package com.finops.auth.dto;

import com.finops.auth.entity.Role;

/**
 * Response returned upon user registration, including Base64 PNG QR code for TOTP 2FA setup.
 */
public record RegisterResponse(
        Long userId,
        String username,
        Role role,
        boolean twoFactorEnabled,
        String qrCodeBase64,
        String otpAuthUri
) {
}
