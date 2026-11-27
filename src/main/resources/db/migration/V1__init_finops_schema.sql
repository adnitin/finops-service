-- =============================================================================
-- Flyway Migration: V1__init_finops_schema.sql
-- Project:          FinOps — B2B Invoice & Accounts Receivable Reconciliation
-- Database:         PostgreSQL 16+
-- Scope:            8 Normalized FinOps Domain Tables + Constraints & Indexes
--                   (Spring Batch metadata tables are managed separately by
--                    spring.batch.jdbc.initialize-schema=always or a V2 script)
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. IAM & Encrypted 2FA Credentials
-- -----------------------------------------------------------------------------
CREATE TABLE app_users (
    id              BIGSERIAL    PRIMARY KEY,
    username        VARCHAR(100) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    totp_secret_enc VARCHAR(255) NOT NULL, -- AES-GCM encrypted Base32 TOTP secret
    is_2fa_enabled  BOOLEAN      NOT NULL DEFAULT FALSE,
    role            VARCHAR(30)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_app_users_role
        CHECK (role IN ('ROLE_FINANCE_ANALYST', 'ROLE_AUDITOR'))
);

-- -----------------------------------------------------------------------------
-- 2. SOX Compliance Audit Trail
-- -----------------------------------------------------------------------------
CREATE TABLE audit_logs (
    id             BIGSERIAL    PRIMARY KEY,
    actor_user_id  BIGINT       REFERENCES app_users(id) ON DELETE SET NULL,
    correlation_id UUID         NOT NULL,
    action         VARCHAR(80)  NOT NULL, -- e.g. AUTH_LOGIN_SUCCESS, BATCH_UPLOADED
    resource_type  VARCHAR(50)  NOT NULL, -- e.g. AUTH, BATCH, DISCREPANCY, LEDGER
    resource_id    VARCHAR(100),
    status_code    INT          NOT NULL,
    ip_address     VARCHAR(45),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_logs_correlation_id ON audit_logs (correlation_id);
CREATE INDEX idx_audit_logs_actor_user_id  ON audit_logs (actor_user_id);
CREATE INDEX idx_audit_logs_created_at     ON audit_logs (created_at DESC);

-- -----------------------------------------------------------------------------
-- 3. Batch Upload Tracking & File-Level Idempotency
-- -----------------------------------------------------------------------------
CREATE TABLE ingestion_batches (
    id                  BIGSERIAL    PRIMARY KEY,
    batch_uuid          UUID         NOT NULL UNIQUE,
    file_name           VARCHAR(255) NOT NULL,
    file_sha256         VARCHAR(64)  NOT NULL UNIQUE, -- Prevents duplicate CSV uploads
    uploaded_by_user_id BIGINT       NOT NULL REFERENCES app_users(id),
    status              VARCHAR(30)  NOT NULL,
    total_rows          INT          NOT NULL DEFAULT 0,
    reconciled_rows     INT          NOT NULL DEFAULT 0,
    quarantined_rows    INT          NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_ingestion_batches_status
        CHECK (status IN ('PROCESSING', 'COMPLETED', 'COMPLETED_WITH_ERRORS', 'FAILED')),
    CONSTRAINT chk_ingestion_batches_counts
        CHECK (total_rows >= 0 AND reconciled_rows >= 0 AND quarantined_rows >= 0)
);

CREATE INDEX idx_ingestion_batches_uploaded_by ON ingestion_batches (uploaded_by_user_id);
CREATE INDEX idx_ingestion_batches_status      ON ingestion_batches (status);

-- -----------------------------------------------------------------------------
-- 4. Master B2B Client Accounts (Upserted by client_code)
-- -----------------------------------------------------------------------------
CREATE TABLE clients (
    id            BIGSERIAL      PRIMARY KEY,
    client_code   VARCHAR(50)    NOT NULL UNIQUE,
    company_name  VARCHAR(150)   NOT NULL,
    billing_email VARCHAR(150)   NOT NULL,
    credit_limit  NUMERIC(14, 2) NOT NULL DEFAULT 50000.00,
    updated_at    TIMESTAMPTZ    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_clients_credit_limit CHECK (credit_limit >= 0)
);

-- -----------------------------------------------------------------------------
-- 5. Parent AR Invoice Headers (Upserted by invoice_number)
-- -----------------------------------------------------------------------------
CREATE TABLE invoices (
    id             BIGSERIAL      PRIMARY KEY,
    invoice_number VARCHAR(50)    NOT NULL UNIQUE,
    client_id      BIGINT         NOT NULL REFERENCES clients(id),
    invoice_date   DATE           NOT NULL,
    due_date       DATE           NOT NULL,
    total_amount   NUMERIC(14, 2) NOT NULL,
    paid_amount    NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    status         VARCHAR(30)    NOT NULL,

    CONSTRAINT chk_invoices_dates        CHECK (due_date >= invoice_date),
    CONSTRAINT chk_invoices_amounts      CHECK (total_amount >= 0 AND paid_amount >= 0 AND paid_amount <= total_amount),
    CONSTRAINT chk_invoices_status       CHECK (status IN ('UNPAID', 'PARTIALLY_PAID', 'PAID', 'OVERDUE'))
);

CREATE INDEX idx_invoices_client_id ON invoices (client_id);
CREATE INDEX idx_invoices_status    ON invoices (status);

-- -----------------------------------------------------------------------------
-- 6. Child Invoice SKU Line Items
-- -----------------------------------------------------------------------------
CREATE TABLE invoice_line_items (
    id          BIGSERIAL      PRIMARY KEY,
    invoice_id  BIGINT         NOT NULL REFERENCES invoices(id) ON DELETE CASCADE,
    sku_code    VARCHAR(50)    NOT NULL,
    description VARCHAR(255),
    quantity    INT            NOT NULL,
    unit_price  NUMERIC(12, 2) NOT NULL,
    tax_rate    NUMERIC(5, 2)  NOT NULL,

    CONSTRAINT uq_invoice_line_items_invoice_sku UNIQUE (invoice_id, sku_code),
    CONSTRAINT chk_line_items_values             CHECK (quantity > 0 AND unit_price >= 0 AND tax_rate >= 0)
);

CREATE INDEX idx_invoice_line_items_invoice_id ON invoice_line_items (invoice_id);

-- -----------------------------------------------------------------------------
-- 7. Immutable Financial Settlement Ledger
-- -----------------------------------------------------------------------------
CREATE TABLE payment_ledger (
    id              BIGSERIAL      PRIMARY KEY,
    transaction_ref VARCHAR(100)   NOT NULL UNIQUE, -- Gateway/UTR idempotency key
    invoice_id      BIGINT         NOT NULL REFERENCES invoices(id),
    batch_id        BIGINT         NOT NULL REFERENCES ingestion_batches(id),
    amount_paid     NUMERIC(14, 2) NOT NULL,
    payment_method  VARCHAR(40)    NOT NULL,
    settled_at      TIMESTAMPTZ    NOT NULL,

    CONSTRAINT chk_payment_ledger_amount CHECK (amount_paid > 0),
    CONSTRAINT chk_payment_ledger_method CHECK (payment_method IN ('NEFT', 'WIRE', 'ACH', 'CARD'))
);

CREATE INDEX idx_payment_ledger_invoice_id ON payment_ledger (invoice_id);
CREATE INDEX idx_payment_ledger_batch_id   ON payment_ledger (batch_id);
CREATE INDEX idx_payment_ledger_settled_at ON payment_ledger (settled_at DESC);

-- -----------------------------------------------------------------------------
-- 8. Dead-Letter Quarantine & Analyst Resolution Audit
-- -----------------------------------------------------------------------------
CREATE TABLE reconciliation_discrepancies (
    id                  BIGSERIAL    PRIMARY KEY,
    batch_id            BIGINT       NOT NULL REFERENCES ingestion_batches(id),
    row_number          INT          NOT NULL,
    raw_csv_line        TEXT         NOT NULL,
    error_code          VARCHAR(50)  NOT NULL, -- e.g. OVERPAYMENT_DETECTED, INVALID_MONETARY_VALUE
    error_reason        TEXT         NOT NULL,
    resolved            BOOLEAN      NOT NULL DEFAULT FALSE,
    resolved_by_user_id BIGINT       REFERENCES app_users(id),
    resolved_at         TIMESTAMPTZ,
    resolution_note     TEXT,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_discrepancies_row_number CHECK (row_number > 0),
    CONSTRAINT chk_discrepancies_resolution_audit
        CHECK (
            (resolved = FALSE AND resolved_by_user_id IS NULL AND resolved_at IS NULL)
            OR
            (resolved = TRUE AND resolved_by_user_id IS NOT NULL AND resolved_at IS NOT NULL)
        )
);

CREATE INDEX idx_discrepancies_batch_id   ON reconciliation_discrepancies (batch_id);
CREATE INDEX idx_discrepancies_unresolved ON reconciliation_discrepancies (batch_id) WHERE resolved = FALSE;

-- -----------------------------------------------------------------------------
-- Trigger: Automatically refresh clients.updated_at on UPDATE
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fn_touch_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_clients_touch_updated_at
    BEFORE UPDATE ON clients
    FOR EACH ROW
    EXECUTE FUNCTION fn_touch_updated_at();