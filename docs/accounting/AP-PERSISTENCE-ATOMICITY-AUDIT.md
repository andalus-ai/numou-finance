# Accounts Payable Persistence and Posting Atomicity Audit

**Status:** audit/design gate; no persistence behavior changed by this milestone.

**Scope inspected:** AP application service and domain aggregate, PostgreSQL repository, V5 schema, repository and service tests, Accounting outbox port/adapter, and canonical journal posting unit of work.

## Executive conclusion

The AP PostgreSQL repository has a useful local transaction boundary: invoice header and invoice lines are written on one JDBC connection and committed or rolled back together. Its tenant-qualified lookup and conditional update also prevent a stale DRAFT snapshot from changing an invoice after another transaction has moved it to POSTED or CANCELLED.

That does **not** establish safe concurrent registration, durable AP event delivery, or atomic AP-to-ledger posting. The current AP workflow must remain unavailable at the public REST edge until these gaps are addressed.

## Findings

### 1. Registration is a read-before-write race

`ApInvoiceService.register` first calls `repository.find(tenantId, id)`, then constructs a DRAFT aggregate and calls `repository.save`.

The PostgreSQL implementation uses `INSERT ... ON CONFLICT (id) DO UPDATE`. The conflict update is permitted when tenant, company, ledger and period match and the stored status is DRAFT. It then deletes and recreates all invoice lines.

Consequences:

- Two concurrent registrations with the same ID and same accounting scope can both pass the initial absence check.
- The second save can update the first DRAFT invoice's vendor, reference, currency, totals and lines instead of reporting a duplicate.
- The existing primary key prevents the same ID from being independently created in another tenant, and the scope predicate rejects cross-scope takeover. Those are useful protections, but they do not make same-scope registration idempotent.
- There is no stable source identity/idempotency key for a supplier-originated invoice, and no unique constraint on a tenant/vendor/source-reference tuple.

**Required direction:** split insert-only registration from state update. Registration should use a plain INSERT with a database uniqueness contract and translate a duplicate into a deterministic conflict or idempotent replay only when a persisted request fingerprint matches. Do not implement idempotency as a preflight SELECT.

### 2. Header and lines are atomic, but aggregate updates have no revision

The repository disables auto-commit, writes the header, replaces line rows, and commits on the same connection. Failure rolls the transaction back. This correctly protects header/line consistency.

The upsert predicate includes `status = 'DRAFT'`. That acts as a coarse state-transition compare-and-set: after one writer posts or cancels, a stale DRAFT update affects zero rows and fails. The existing Testcontainers test verifies a stale DRAFT cannot overwrite a POSTED invoice.

However:

- There is no aggregate revision/version column.
- There is no explicit expected-version parameter in the repository contract.
- The status predicate cannot protect future mutable DRAFT edits or distinguish two concurrent DRAFT revisions.
- The repository rewrites all lines on every save, increasing contention and making line-level audit history impossible.

**Required direction:** introduce an explicit monotonically increasing revision with compare-and-set update semantics. Make registration insert-only. Keep immutable posted/cancelled state. Decide whether draft edits are supported; if so, each edit must require expected revision and be audited. Avoid adding a version column without a staged migration and tests for existing rows.

### 3. Domain events are not durably published

The aggregate creates `VendorInvoiceRegistered` when constructed and `SupplierInvoicePosted` when posted. The repository persists only invoice header and line tables; it does not serialize or clear/persist aggregate events.

The Accounting outbox has a durable JDBC adapter and supports saving an `OutboxEvent` on a supplied connection, but AP's `save` method does not use it. No AP-specific transactional unit-of-work connects invoice persistence to outbox insertion in the inspected implementation.

Consequences:

- A process failure after the AP commit can lose the in-memory event permanently.
- A caller cannot safely infer event delivery from successful `save`.
- The AP events currently lack an explicit tenant/ledger envelope needed by the accounting outbox contract.
- The existing AP tests assert that the in-memory aggregate emits `SupplierInvoicePosted`, not that a durable outbox record exists or can be replayed.

**Required direction:** define a typed AP event envelope carrying tenant, company, ledger, period, aggregate ID, aggregate revision, event ID, schema version and occurrence time. Persist the state transition and outbox event in the same transaction/connection. Use stable event identity and payload fingerprint semantics so retries cannot create duplicate effects. Do not publish directly to a broker before the database commit.

### 4. AP posting is not currently an accounting journal posting

`VendorInvoice.post` changes status to POSTED and emits `SupplierInvoicePosted`. `ApInvoiceService.post` then calls repository.save. The inspected flow does not invoke the canonical `JournalPostingService`, `JournalPostingUnitOfWork`, or an AP posting orchestration use case. The AP event has no in-repository consumer in the inspected source tree.

Therefore POSTED currently means the AP aggregate was transitioned, not that a balanced journal was atomically committed. The endpoint description "Post a vendor invoice to AP subledger" must not be interpreted as proof of General Ledger posting.

**Required direction:** introduce an explicit AP posting orchestration contract that:
1. loads and authorizes the invoice in tenant/company/ledger/period scope;
2. validates the accounting period, vendor/account mappings, currency and tax treatment;
3. creates a balanced journal through the canonical Accounting posting use case;
4. atomically coordinates AP lifecycle state, journal, durable idempotency and outbox records—or uses a rigorously specified saga/outbox state machine if a single database transaction is impossible;
5. prevents duplicate source invoices and duplicate journal effects under concurrent retries;
6. preserves a durable link from AP invoice revision to journal entry ID and posting outcome.

Do not create a second ledger or duplicate journal posting rules in AP.

### 5. Current tests do not cover the production failure modes

Existing tests cover persistence/reconstitution, tenant-qualified lookup, cross-scope overwrite rejection, stale DRAFT rejection after POSTED, basic application lifecycle, and authorization-before-mutation.

Missing coverage includes:

- concurrent same-ID registration in the same scope;
- concurrent same-ID registration with conflicting payloads;
- duplicate source reference policy and durable idempotent replay;
- concurrent post/cancel races and exactly-one-winner assertions;
- transaction rollback when line persistence fails;
- state + outbox atomicity and event replay;
- AP-to-journal atomicity or saga recovery;
- optimistic revision conflict for DRAFT edits;
- migration behavior for existing invoices.

## Ownership and design constraints

- AP owns supplier invoice lifecycle and AP-specific source references.
- Accounting remains the sole owner of journal creation, posting validation, fiscal-period posting rules and ledger balances.
- The existing canonical journal posting use case and its unit of work must be reused; AP must not write journal or account tables directly.
- The shared Accounting outbox is an infrastructure mechanism, not a second AP event bus.
- Security authorization must be evaluated using verified principal context and concrete company/ledger resource scope before sensitive reads and writes.
- Any cross-capability contract must be versioned and idempotent. Preserve source references and immutable posted facts.

## Acceptance gate for implementation

Do not re-enable AP REST writes until all of the following are demonstrated:

1. Insert-only registration with database-enforced uniqueness and durable idempotency semantics.
2. Revision-based compare-and-set for mutable lifecycle transitions.
3. Atomic invoice header/line/outbox persistence.
4. A documented and tested AP-to-ledger posting transaction or recovery-safe saga.
5. Exactly-once financial effect under at-least-once delivery, achieved through durable idempotency rather than broker assumptions.
6. Tenant, company, ledger and period isolation tests, including concurrent tests against PostgreSQL.
7. Audit trail that identifies the verified actor, operation, invoice revision, journal reference and policy decision.
8. Migration and rollback strategy for existing AP rows.

## Deliberately not changed here

This audit does not add a speculative version column, event schema, new AP unit of work or journal integration. Those changes need a reviewed contract and migration plan first. The previously merged REST quarantine remains the safety boundary while the implementation is designed.
