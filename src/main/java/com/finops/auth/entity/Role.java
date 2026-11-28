package com.finops.auth.entity;

/**
 * Authorization roles supported by the FinOps platform.
 * Matches the {@code chk_app_users_role} check constraint in V1 schema.
 */
public enum Role {
    ROLE_FINANCE_ANALYST,
    ROLE_AUDITOR
}
