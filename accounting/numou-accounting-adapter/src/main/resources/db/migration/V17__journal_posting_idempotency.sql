SET search_path TO accounting, public;
CREATE TABLE IF NOT EXISTS journal_posting_idempotency (
    tenant_id VARCHAR(128) NOT NULL,
    ledger_id VARCHAR(128) NOT NULL,
    source_type VARCHAR(128) NOT NULL,
    source_id VARCHAR(256) NOT NULL,
    journal_id UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_journal_posting_idempotency PRIMARY KEY
        (tenant_id, ledger_id, source_type, source_id),
    CONSTRAINT uq_journal_posting_idempotency_journal UNIQUE (tenant_id, ledger_id, journal_id)
);
CREATE INDEX IF NOT EXISTS idx_journal_posting_idempotency_created_at
    ON journal_posting_idempotency (created_at);
