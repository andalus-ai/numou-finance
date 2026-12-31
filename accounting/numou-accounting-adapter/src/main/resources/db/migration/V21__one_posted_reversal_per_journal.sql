SET search_path TO accounting, public;

-- Fail closed if historical data already contains ambiguous duplicate full reversals.
DO $$
BEGIN
    IF EXISTS (
        SELECT tenant_id, ledger_id, reversal_of_entry_id
          FROM accounting.journal_entry
         WHERE reversal_of_entry_id IS NOT NULL
           AND status = 'POSTED'
         GROUP BY tenant_id, ledger_id, reversal_of_entry_id
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION
            'Cannot enforce one posted reversal per original journal: duplicate historical reversals require reconciliation';
    END IF;
END
$$;

-- Reversal rows point to the original through reversal_of_entry_id. Historical
-- REVERSED original rows are excluded because that legacy field had the opposite meaning.
CREATE UNIQUE INDEX uq_journal_entry_one_posted_reversal
    ON accounting.journal_entry (tenant_id, ledger_id, reversal_of_entry_id)
    WHERE reversal_of_entry_id IS NOT NULL
      AND status = 'POSTED';
