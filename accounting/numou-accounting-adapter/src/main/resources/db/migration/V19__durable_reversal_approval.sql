SET search_path TO accounting, public;

CREATE TABLE accounting.reversal_approval (
    id UUID NOT NULL,
    tenant_id VARCHAR(64) NOT NULL,
    ledger_id VARCHAR(64) NOT NULL,
    original_journal_id VARCHAR(64) NOT NULL,
    original_journal_fingerprint CHAR(64) NOT NULL,
    accounting_date DATE NOT NULL,
    reason VARCHAR(400) NOT NULL,
    requester_principal_id VARCHAR(256) NOT NULL,
    policy_version VARCHAR(128) NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    state VARCHAR(16) NOT NULL,
    approver_principal_id VARCHAR(256),
    decision_reason VARCHAR(400),
    decided_at TIMESTAMPTZ,
    expired_at TIMESTAMPTZ,
    consumed_by_reversal_id VARCHAR(64),
    consumed_at TIMESTAMPTZ,
    request_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_reversal_approval PRIMARY KEY (tenant_id, ledger_id, id),
    CONSTRAINT uq_reversal_approval_request UNIQUE (tenant_id, ledger_id, request_key),
    CONSTRAINT fk_reversal_approval_original
        FOREIGN KEY (tenant_id, ledger_id, original_journal_id)
        REFERENCES accounting.journal_entry (tenant_id, ledger_id, id),
    CONSTRAINT fk_reversal_approval_consumed_reversal
        FOREIGN KEY (tenant_id, ledger_id, consumed_by_reversal_id)
        REFERENCES accounting.journal_entry (tenant_id, ledger_id, id),
    CONSTRAINT ck_reversal_approval_state CHECK
        (state IN ('REQUESTED', 'APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED', 'CONSUMED')),
    CONSTRAINT ck_reversal_approval_expiry CHECK (expires_at > requested_at),
    CONSTRAINT ck_reversal_approval_version CHECK (version >= 0),
    CONSTRAINT ck_reversal_approval_consumption CHECK
        ((state = 'CONSUMED' AND consumed_by_reversal_id IS NOT NULL AND consumed_at IS NOT NULL)
         OR (state <> 'CONSUMED' AND consumed_by_reversal_id IS NULL AND consumed_at IS NULL))
);

CREATE INDEX idx_reversal_approval_pending
    ON accounting.reversal_approval (tenant_id, ledger_id, state, expires_at);

CREATE INDEX idx_reversal_approval_original
    ON accounting.reversal_approval (tenant_id, ledger_id, original_journal_id, requested_at DESC);

CREATE TABLE accounting.reversal_approval_event (
    tenant_id VARCHAR(64) NOT NULL,
    ledger_id VARCHAR(64) NOT NULL,
    approval_id UUID NOT NULL,
    sequence BIGINT NOT NULL,
    event_type VARCHAR(16) NOT NULL,
    actor_principal_id VARCHAR(256) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    details VARCHAR(400),
    PRIMARY KEY (tenant_id, ledger_id, approval_id, sequence),
    CONSTRAINT fk_reversal_approval_event
        FOREIGN KEY (tenant_id, ledger_id, approval_id)
        REFERENCES accounting.reversal_approval (tenant_id, ledger_id, id),
    CONSTRAINT ck_reversal_approval_event_type CHECK
        (event_type IN ('REQUESTED', 'APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED', 'CONSUMED'))
);

CREATE OR REPLACE FUNCTION accounting.reject_reversal_approval_event_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'reversal_approval_event is append-only';
END;
$$;

CREATE TRIGGER trg_reversal_approval_event_append_only
    BEFORE UPDATE OR DELETE ON accounting.reversal_approval_event
    FOR EACH ROW EXECUTE FUNCTION accounting.reject_reversal_approval_event_mutation();
