# Payables Accounting Posting Integration Audit

**Status:** Implementation gate; no runtime integration is authorized by this audit alone.
**Scope:** P2 of the source-neutral Accounts Payable capability.
**Baseline:** `main` at `48e25762eed2083c7a33def260df2f30afb041c9`.

## Decision

Do not add a Payables-specific journal writer, account-code resolver, reversal engine, or second posting port implementation. Reuse the Accounting application posting boundary after its required M1 correctness gaps are closed.

The existing `SupplierInvoicePostedRule` is a useful legacy mapping example, but it is not a safe generic payable integration contract. It consumes vendor-invoice line details and account-code strings, and therefore cannot represent source-neutral obligations without leaking source-specific accounting classification into Payables.

## Verified current implementation

### Reusable assets

- `JournalPostingService` is the current central application orchestration entry point used by `PostJournalEntryHandler`.
- It already constructs the shared Foundation `Money` type and scopes account and fiscal-period reads by tenant and ledger.
- `PostJournalEntryCommand` carries tenant, ledger, source type and source ID.
- `JournalEntry` enforces balanced debit/credit totals and retains tenant/ledger identity.
- `SupplierInvoicePostedRule` maps legacy vendor invoice lines to a balanced `PostingInstruction`.
- `JournalEntryReversalService` and `ReverseJournalEntryHandler` provide existing reversal paths, but they are not equivalent to the required immutable, atomic correction workflow.

### Blocking correctness gaps

The current `JournalPostingService` still:

1. Derives accounting date from server-generated `entryDate`; the command has no explicit accounting date.
2. Allows a missing fiscal period to proceed. It only rejects a present closed period when strict locking is enabled.
3. Saves account changes, journal, and outbox through separate repository calls; the documented single-transaction write set is not implemented.
4. Publishes projections inline after saving outbox records.
5. Has no durable tenant/ledger/source idempotency contract in `PostJournalEntryCommand`.

The reversal handlers also mutate the original journal to `REVERSED` and persist it alongside the reversal. The repository's canonical-posting decision requires posted history to remain immutable and corrections to be separately linked entries. The current reversal implementation therefore needs a reviewed compatibility migration before Payables relies on it.

These gaps are independently recorded in `docs/accounting/CANONICAL-JOURNAL-POSTING-M1.md` and `AGENTS.md`. This audit does not reimplement them.

## Payables-specific gap

`SupplierInvoicePostedRule` takes `VendorInvoicePosted`, including invoice lines with caller-supplied `accountCode`, `apAccount`, and optional `taxAccount`. This is tied to vendor invoice detail and is not a generic classification policy.

The new `PayableObligation` contains an opaque source reference, payee reference, scope, amount and currency. It deliberately does not contain expense, tax, inventory, asset, project or AP-control account codes. That separation is correct and must be preserved.

A source-neutral payable cannot always be posted as a simple debit to one expense account and credit to AP. The debit may represent inventory, a capital asset, project/WIP, expense, tax recoverable, withholding or a split distribution. Those classifications must be supplied by a versioned Finance posting policy or a source-provided, approved accounting distribution contract—not guessed from the payee or source name.

## Target integration contract

When the canonical Accounting M1 path is ready, add a thin Payables-to-Accounting application adapter with these semantics:

- Input: payable ID and revision, tenant/company/ledger scope, accounting date, currency, exact approved amount, source identity, actor and idempotency identity.
- Classification: resolve an effective-dated posting policy within tenant/company/ledger scope. Policy returns one or more debit distributions and the AP control-account credit role. It must not accept arbitrary chart account IDs from Commerce.
- Validation: ensure distribution totals equal the approved payable amount; currency/rounding and any functional-currency conversion are explicit; resolve every account and fiscal period in the same scope.
- Posting: delegate to the single canonical Accounting posting use case. Payables must not create or persist `JournalEntry` directly.
- Receipt: persist a stable posting reference/status against the payable using the same idempotency identity; an ambiguous result is resolved by querying the canonical posting identity, never by generating a new one.
- Correction: adjustments and reversals create new linked accounting entries and payable revision records. Never rewrite an already posted journal.
- Reconciliation: expose AP open-item balances by tenant/company/ledger/currency and reconcile them to the configured AP control-account balance.

## Required order of work

1. Complete Accounting canonical posting M1.1–M1.3: one application use case, explicit accounting date and period policy, durable idempotency, atomic unit of work including journal/balance/idempotency/outbox, replay safety and linked immutable reversals.
2. Define and implement effective-dated semantic account roles and a posting-policy contract. Audit existing chart-of-accounts/MDM and accounting-policy modules first; do not create duplicate account mapping masters.
3. Add Payables posting request/receipt contracts and an adapter that delegates to the canonical application use case.
4. Add integration tests for multi-line distributions, tax/withholding cases, cross-currency policy, closed/missing periods, tenant isolation, duplicate source events, ambiguous outcomes, transaction rollback, reversal linkage and AP-to-GL reconciliation.

## Explicit non-goals

- No new Money type.
- No direct Payables dependency on Commerce or source-domain entities.
- No chart-of-accounts IDs supplied by source capabilities.
- No second journal, ledger, outbox or idempotency framework.
- No assumption that the existing vendor invoice posting rule is generic.
- No runtime posting enabled while canonical posting atomicity and replay guarantees remain incomplete.

## Acceptance gate

P2 runtime work may begin only when the canonical Accounting path passes its own M1 acceptance criteria. Until then, this audit is the implementation contract and the blocker is an Accounting capability gap, not a missing Payables class.
