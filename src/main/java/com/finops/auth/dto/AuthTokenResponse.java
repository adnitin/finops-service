package com.finops.auth.dto;

import com.finops.auth.entity.AppUser;
import com.finops.auth.entity.Role;
import com.finops.auth.security.AuthStage;

/**
 * JWT authentication response returned for both Stage 1 (pre-2FA) and Stage 2 (full-access) logins.
 */
public record AuthTokenResponse(
        String token,
        String tokenType,
        AuthStage stage,
        long expiresInSeconds,
        String username,
        Role role,
        boolean twoFactorEnabled
) {
    public static AuthTokenResponse of(
            String token,
            AuthStage stage,
            long expirationMs,
            AppUser user) {
        return new AuthTokenResponse(
                token,
                "Bearer",
                stage,
                expirationMs / 1000L,
                user.getUsername(),
                user.getRole(),
                user.isTwoFactorEnabled()
        );
    }
}
