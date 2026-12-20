SET search_path TO accounting, public;

-- Preserve historical rows, but refuse to install uniqueness if the data already
-- contains multiple full reversals for one original. Resolve those records explicitly.
DO $$
BEGIN
    IF EXISTS (
        SELECT tenant_id, ledger_id, reversal_of_entry_id
          FROM accounting.journal_entry
         WHERE reversal_of_entry_id IS NOT NULL
         GROUP BY tenant_id, ledger_id, reversal_of_entry_id
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION
            'Cannot enforce one full reversal per original: duplicate reversal_of_entry_id values exist. '
            'Inspect accounting.journal_entry grouped by tenant_id, ledger_id, reversal_of_entry_id and reconcile manually.';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM accounting.journal_entry reversal
          LEFT JOIN accounting.journal_entry original
            ON original.id = reversal.reversal_of_entry_id
           AND original.tenant_id = reversal.tenant_id
           AND original.ledger_id = reversal.ledger_id
         WHERE reversal.reversal_of_entry_id IS NOT NULL
           AND original.id IS NULL
    ) THEN
        RAISE EXCEPTION
            'Cannot enforce reversal relationship integrity: dangling or cross-tenant reversal_of_entry_id values exist.';
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_journal_one_full_reversal
    ON accounting.journal_entry (tenant_id, ledger_id, reversal_of_entry_id)
    WHERE reversal_of_entry_id IS NOT NULL;

ALTER TABLE accounting.journal_entry
    DROP CONSTRAINT IF EXISTS fk_journal_reversal_scope;

ALTER TABLE accounting.journal_entry
    ADD CONSTRAINT fk_journal_reversal_scope
    FOREIGN KEY (tenant_id, ledger_id, reversal_of_entry_id)
    REFERENCES accounting.journal_entry (tenant_id, ledger_id, id)
    DEFERRABLE INITIALLY IMMEDIATE;
