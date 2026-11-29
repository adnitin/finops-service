package com.finops.auth.security;

/**
 * Two-stage JWT authentication phases:
 * <ul>
 *   <li>{@link #STAGE_1}: Short-lived pre-2FA token issued after password verification (5 minutes).</li>
 *   <li>{@link #STAGE_2}: Full-access session token issued after 2FA TOTP verification (30 minutes).</li>
 * </ul>
 */
public enum AuthStage {
    STAGE_1,
    STAGE_2
}
