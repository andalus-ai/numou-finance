-- Preserve transaction and functional/base currency amounts independently.
ALTER TABLE accounting.journal_line
    ADD COLUMN IF NOT EXISTS base_debit_amount NUMERIC(24, 8),
    ADD COLUMN IF NOT EXISTS base_credit_amount NUMERIC(24, 8),
    ADD COLUMN IF NOT EXISTS base_currency VARCHAR(3);

UPDATE accounting.journal_line
   SET base_debit_amount = COALESCE(base_debit_amount, debit_amount),
       base_credit_amount = COALESCE(base_credit_amount, credit_amount),
       base_currency = COALESCE(base_currency, currency)
 WHERE base_debit_amount IS NULL
    OR base_credit_amount IS NULL
    OR base_currency IS NULL;

ALTER TABLE accounting.journal_line
    ALTER COLUMN base_debit_amount SET NOT NULL,
    ALTER COLUMN base_credit_amount SET NOT NULL,
    ALTER COLUMN base_currency SET NOT NULL;
