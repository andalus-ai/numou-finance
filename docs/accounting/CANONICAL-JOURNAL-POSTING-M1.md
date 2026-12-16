# Canonical Journal Posting — M1

## Status

Architecture decision and implementation gate for the Accounting M1 milestone. This document records the required end state and the repository gaps verified during the initial audit. It does not claim that the implementation is complete.

## Ownership

The Accounting application layer owns the single posting use case. The CQRS command handler, REST entry point, source-capability integrations and any retained compatibility service are adapters to that use case. They must not contain their own posting algorithm.

## Required command context

A posting request carries:

- tenant and ledger identifiers;
- accounting date (separate from the server-side creation timestamp);
- journal lines with account identifiers, debit/credit amounts and currencies;
- source type and stable source identifier;
- idempotency key or equivalent durable command identity;
- actor, correlation and causation metadata.

The shared Foundation `Money` type remains the only neutral money primitive. Currency conversion, functional-currency amounts, rounding and rate provenance must be explicit policy inputs rather than inferred from a journal timestamp.

## Required posting sequence

1. Validate command scope, source identity and idempotency key.
2. Resolve the tenant/ledger fiscal period and enforce the configured missing/closed-period policy.
3. Resolve all accounts in the same tenant/ledger scope and validate status, posting eligibility and currency policy.
4. Construct and validate the balanced journal, including line-level debit/credit exclusivity and non-zero amounts.
5. Persist the journal, account/balance projection mutations, idempotency result and outbox events in one transaction.
6. Commit before asynchronous projection consumers act. Projection failures are retried from the outbox and do not cause a second ledger movement.
7. On replay, return the prior posting result without changing balances or creating another event.

A repository sequence that opens independent JDBC connections for each save is not a transaction. The application needs an explicit unit-of-work/transaction boundary implemented by the persistence adapter, or a single adapter operation that owns the complete atomic write set.

## Corrections and immutability

A posted journal is an immutable accounting fact. Reversal creates a new journal in the same tenant and ledger, links it to the original, swaps debit and credit amounts, and posts through the same canonical posting boundary. The original remains POSTED and queryable. Adjustments are also new linked entries. Any legacy status field or migration behavior must be reviewed for compatibility before removal.

## Verified gaps at M0

- `GeneralLedgerService.postJournalEntry` and `PostJournalEntryHandler.handle` independently build and post journal entries. The former uses unscoped account and fiscal-period repository methods and does not preserve the command tenant/ledger on the created journal.
- The CQRS handler uses scoped account and fiscal-period reads, but currently permits a missing active period and performs account saves, journal save and outbox saves as sequential repository operations.
- The PostgreSQL account, journal and outbox adapters each acquire their own JDBC connection. The journal adapter makes its own journal-header/line write atomic, but that does not make the full posting (account updates + journal + outbox) atomic.
- The CQRS handler calls projection publication inline after saving the outbox. Projection delivery should be driven from committed outbox records and be retryable.
- The existing posting command has tenant and ledger scope and source type/id fields, but it does not yet express an accounting date or a durable idempotency key.
- The repository already has a separate idempotency hardening area; inspect and reuse it rather than creating another idempotency framework.

## M1 implementation slices

### M1.1 — Contract and orchestration
- Introduce the canonical posting application use case and make the CQRS handler delegate to it.
- Extend the command contract compatibly with accounting date and durable idempotency metadata.
- Keep any legacy service temporarily source-compatible, but route it to the canonical use case; remove the legacy constructor/path only after consumers are migrated.

### M1.2 — Atomic persistence
- Add a transaction/unit-of-work port in the application layer.
- Implement it in the PostgreSQL adapter so account changes, journal header/lines, idempotency record and outbox inserts share one JDBC connection and transaction.
- Add rollback tests that fail each write stage and prove no partial ledger movement remains.

### M1.3 — Replay, period and corrections
- Enforce the explicit fiscal-period policy.
- Add durable source/idempotency uniqueness scoped to tenant and ledger.
- Make reversal a new linked posted entry without mutating the original posted status.
- Add concurrency, replay, tenant-isolation and immutability tests.

## Acceptance criteria

- Exactly one posting algorithm exists in the Accounting application layer.
- No new posting path uses unscoped account, journal or fiscal-period reads.
- A committed posting includes journal, balance/projection mutations, idempotency result and outbox rows atomically.
- Duplicate source commands do not duplicate ledger movements or events.
- Historical posted journals remain immutable; corrections are separately queryable linked entries.
- Adapter integration tests demonstrate transaction rollback and concurrent idempotency.
