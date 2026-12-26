SET search_path TO accounting, public;

-- Standards are global reference data: they are not tenant-owned and never
-- share the lifecycle of tenant ledgers or journals.
CREATE TABLE accounting.accounting_standard_release (
    version_id VARCHAR(160) PRIMARY KEY,
    standard_id VARCHAR(160) NOT NULL,
    identifier VARCHAR(80) NOT NULL,
    framework VARCHAR(40) NOT NULL,
    title VARCHAR(500) NOT NULL,
    published_on DATE NOT NULL,
    effective_from DATE NOT NULL,
    effective_until_exclusive DATE,
    early_adoption_from DATE,
    source_uri TEXT NOT NULL,
    source_revision VARCHAR(160) NOT NULL,
    metadata_sha256 CHAR(64) NOT NULL,
    registered_by VARCHAR(256) NOT NULL,
    registered_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_standard_framework CHECK
        (framework IN ('SAK_INDONESIA', 'SAK_ENTITAS_PRIVAT', 'SAK_EMKM',
                        'SAK_INTERNASIONAL', 'SAK_SYARIAH')),
    CONSTRAINT ck_standard_effective_window CHECK
        (effective_until_exclusive IS NULL OR effective_until_exclusive > effective_from),
    CONSTRAINT ck_standard_early_adoption CHECK
        (early_adoption_from IS NULL OR early_adoption_from <= effective_from),
    CONSTRAINT ck_standard_metadata_hash CHECK (metadata_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT uq_standard_release_version UNIQUE (standard_id, version_id)
);

CREATE INDEX idx_standard_release_framework_period
    ON accounting.accounting_standard_release
       (framework, effective_from, effective_until_exclusive);

CREATE TABLE accounting.accounting_standard_alias (
    alias_id UUID PRIMARY KEY,
    alias_identifier VARCHAR(80) NOT NULL,
    canonical_identifier VARCHAR(80) NOT NULL,
    relationship VARCHAR(16) NOT NULL,
    effective_on DATE NOT NULL,
    source_uri TEXT NOT NULL,
    source_revision VARCHAR(160) NOT NULL,
    registered_by VARCHAR(256) NOT NULL,
    registered_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_standard_alias_relationship CHECK
        (relationship IN ('RENUMBERED', 'REPLACED', 'RELATED')),
    CONSTRAINT ck_standard_alias_distinct CHECK
        (upper(trim(alias_identifier)) <> upper(trim(canonical_identifier)))
);

CREATE INDEX idx_standard_alias_lookup
    ON accounting.accounting_standard_alias (upper(trim(alias_identifier)), effective_on);

-- Lifecycle is represented as an append-only event stream. The release row
-- itself remains immutable; publication status is derived from the latest event.
CREATE TABLE accounting.accounting_standard_release_event (
    version_id VARCHAR(160) NOT NULL
        REFERENCES accounting.accounting_standard_release(version_id),
    sequence BIGINT NOT NULL,
    event_type VARCHAR(16) NOT NULL,
    actor_principal_id VARCHAR(256) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    reason VARCHAR(1000),
    PRIMARY KEY (version_id, sequence),
    CONSTRAINT ck_standard_release_event_type CHECK
        (event_type IN ('REGISTERED', 'ISSUED', 'EFFECTIVE', 'SUPERSEDED', 'WITHDRAWN'))
);

-- A report stores the exact basis resolved at issuance time. It is tenant- and
-- ledger-scoped, but deliberately does not reference mutable "current" status.
CREATE TABLE accounting.reporting_basis_snapshot (
    tenant_id VARCHAR(64) NOT NULL,
    ledger_id VARCHAR(64) NOT NULL,
    snapshot_id UUID NOT NULL,
    entity_id VARCHAR(160) NOT NULL,
    framework VARCHAR(40) NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    early_adoption BOOLEAN NOT NULL DEFAULT FALSE,
    registry_revision VARCHAR(160) NOT NULL,
    snapshot_payload JSONB NOT NULL,
    snapshot_sha256 CHAR(64) NOT NULL,
    issued_report_id VARCHAR(160),
    created_by VARCHAR(256) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, ledger_id, snapshot_id),
    CONSTRAINT ck_reporting_basis_framework CHECK
        (framework IN ('SAK_INDONESIA', 'SAK_ENTITAS_PRIVAT', 'SAK_EMKM',
                        'SAK_INTERNASIONAL', 'SAK_SYARIAH')),
    CONSTRAINT ck_reporting_basis_period CHECK (period_end >= period_start),
    CONSTRAINT ck_reporting_basis_hash CHECK (snapshot_sha256 ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_reporting_basis_entity_period
    ON accounting.reporting_basis_snapshot
       (tenant_id, ledger_id, entity_id, period_start, period_end);

CREATE TABLE accounting.reporting_basis_snapshot_standard (
    tenant_id VARCHAR(64) NOT NULL,
    ledger_id VARCHAR(64) NOT NULL,
    snapshot_id UUID NOT NULL,
    ordinal INTEGER NOT NULL,
    version_id VARCHAR(160) NOT NULL,
    standard_id VARCHAR(160) NOT NULL,
    identifier VARCHAR(80) NOT NULL,
    PRIMARY KEY (tenant_id, ledger_id, snapshot_id, ordinal),
    CONSTRAINT fk_reporting_basis_snapshot_standard
        FOREIGN KEY (tenant_id, ledger_id, snapshot_id)
        REFERENCES accounting.reporting_basis_snapshot (tenant_id, ledger_id, snapshot_id),
    CONSTRAINT ck_reporting_basis_ordinal CHECK (ordinal >= 0)
);

CREATE INDEX idx_reporting_basis_snapshot_standard_version
    ON accounting.reporting_basis_snapshot_standard (version_id);

-- All registry changes and issued snapshots are append-only. Corrections are
-- new releases/events/snapshots, never in-place edits to historical evidence.
CREATE OR REPLACE FUNCTION accounting.reject_append_only_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only; insert a new version or event instead', TG_TABLE_NAME;
END;
$$;

CREATE TRIGGER trg_standard_release_immutable
    BEFORE UPDATE OR DELETE ON accounting.accounting_standard_release
    FOR EACH ROW EXECUTE FUNCTION accounting.reject_append_only_mutation();

CREATE TRIGGER trg_standard_alias_immutable
    BEFORE UPDATE OR DELETE ON accounting.accounting_standard_alias
    FOR EACH ROW EXECUTE FUNCTION accounting.reject_append_only_mutation();

CREATE TRIGGER trg_standard_release_event_immutable
    BEFORE UPDATE OR DELETE ON accounting.accounting_standard_release_event
    FOR EACH ROW EXECUTE FUNCTION accounting.reject_append_only_mutation();

CREATE TRIGGER trg_reporting_basis_snapshot_immutable
    BEFORE UPDATE OR DELETE ON accounting.reporting_basis_snapshot
    FOR EACH ROW EXECUTE FUNCTION accounting.reject_append_only_mutation();

CREATE TRIGGER trg_reporting_basis_snapshot_standard_immutable
    BEFORE UPDATE OR DELETE ON accounting.reporting_basis_snapshot_standard
    FOR EACH ROW EXECUTE FUNCTION accounting.reject_append_only_mutation();

COMMENT ON TABLE accounting.accounting_standard_release IS
    'Global immutable metadata for one accounting-standard release; not a tenant ledger.';
COMMENT ON TABLE accounting.accounting_standard_release_event IS
    'Append-only publication lifecycle events; latest event determines release status.';
COMMENT ON TABLE accounting.reporting_basis_snapshot IS
    'Immutable tenant/ledger-scoped reporting-basis evidence captured with report issuance.';
