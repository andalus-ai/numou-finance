# Numou Finance Contributor and Agent Guidelines

These rules complement the [Numou Core contributor guidelines](https://github.com/andalus-ai/numu/blob/main/AGENTS.md). Treat repository code and tests as the current implementation; architecture targets are not proof of completeness.

## Before changing code

1. Identify the financial invariant and its owning Finance capability.
2. Inspect the relevant public contract, implementation, tests, migrations, Maven parent and consumers.
3. Preserve existing artifact coordinates and public behavior unless a reviewed migration explicitly changes them.
4. Prefer a coherent milestone-sized change with tests and documented acceptance criteria.

## Financial boundaries

- Accounting owns journals, posting, fiscal periods, close and financial statements.
- Payment owns payment execution and provider lifecycle; it does not own accounting or wallet balances.
- Wallet owns account balance policy, holds and immutable movements; it is not a payment-method abstraction.
- Billing owns invoices and billing obligations; revenue recognition remains a distinct accounting policy/process.
- Budget is owned by the separate `andalus-ai/numou-budget` repository. Finance may consume versioned budget references, authorization outcomes and commitment references through public contracts; Finance must not implement or persist budget plans, allocations, commitments, controls, forecasts, balances or availability decisions. It does not execute procurement or spend.
- Treasury owns liquidity, cash positioning and treasury operations.
- Tax owns tax calculation/filing contracts; tax rules must be effective-dated and jurisdiction-aware.
- The target `andalus-ai/numou-syirkah` capability owns Sharia-specific Syirkah agreement terms, allocation, profit distribution, partner subledger and liability decisions. Finance owns general-ledger posting, payment execution and external settlement rails. The current `syirkah/` and Accounting Islamic modules are transitional source implementations; do not add new duplicate Syirkah domain behavior to Finance. Preserve contract revisions, tenant scope and settlement replay safety during extraction.
- Source capabilities own source facts (orders, procurement, bookings, delivery, workforce eligibility); Finance consumes stable references and owns the financial consequence.

### M1 boundary decisions — mandatory

Follow [FINANCE-BOUNDARY-DECISIONS.md](docs/architecture/FINANCE-BOUNDARY-DECISIONS.md) when changing Accounting, Islamic Finance, Treasury, Tax, Money or Document integration. Follow the Budget ownership rule above when integrating budget authorization or commitments.

- Numou Core/Foundation is the sole owner of neutral Money primitives. Never introduce a competing Finance Money value object.
- Accounting owns the ledger and posting lifecycle. Other capabilities request postings through explicit Accounting application contracts; they do not write ledger tables or implement parallel ledgers.
- Islamic Finance owns Islamic contract terms and calculation/allocation policies. Accounting owns journal posting and financial statements. Conventional Accounting Domain code must not depend on Islamic-specific implementation classes.
- Treasury owns cash position, liquidity, cash pools, debt/investment operations and bank movement lifecycle. Accounting Treasury may own only accounting-facing mapping, reconciliation views or posting integration; do not move or delete modules until consumers and public types are inventoried.
- Tax owns jurisdictional rules, tax determination/calculation and tax obligations. Accounting Tax may own accounting classification and ledger mapping only; never add a second tax calculation engine.
- Document remains a separate capability. Accounting consumes stable document references/contracts and must not embed Document persistence entities.
- Keep cross-capability dependencies acyclic and contract-based. Domain modules must not depend on runtime/framework or infrastructure adapters.
- Record currency, scale, rounding, rate source, effective time and policy version wherever a financial calculation requires them.
- Preserve artifact coordinates and database compatibility until a staged migration and consumer impact review are complete.

Do not create a second `Money` value object. Shared neutral Money primitives remain in Numou Core/Foundation.

### Accounting journal-posting rules — M1

- There must be one canonical application use case for posting a journal entry. CQRS handlers, REST resources, integrations and compatibility services must delegate to it; they must not independently construct, validate, mutate balances, persist journals or publish accounting events.
- The canonical posting contract must require explicit tenant, ledger and accounting-date context. Do not use default tenant/ledger compatibility constructors for new posting paths.
- Resolve every account and fiscal period inside the same tenant/ledger scope. A missing or closed period must follow an explicit configured policy; never silently treat a missing period as permission to post.
- A successful posting must atomically persist the immutable journal, all ledger/balance projection changes, the durable idempotency result and outbox records. If the existing adapters cannot share one database transaction, add a transaction/unit-of-work port and implement it in the adapter; do not claim atomicity from sequential repository calls.
- Use a stable source identity and idempotency key for integrations. A replay that already posted must return the original result and must not apply balances or emit another event.
- Posted journals are immutable. Corrections are separate linked reversal/adjustment entries; do not rewrite a posted entry into a reversed state as the only record of correction.
- Projection refresh/publication must be replay-safe and must not be required for the journal commit to succeed. Prefer outbox-driven asynchronous projection updates.
- Do not remove legacy APIs or constructors until all callers and tests are migrated. During migration, compatibility paths must delegate to the canonical use case and must not retain posting logic.
- Add regression tests for tenant/ledger isolation, duplicate source events, missing/closed fiscal periods, concurrent postings, transaction rollback at each persistence boundary, immutable posted history and reversal linkage.

### Accounts Payable persistence — M1.2

- Production AP runtime must bind `VendorInvoiceRepository` to the PostgreSQL adapter; the in-memory repository is test-only/non-durable and must never be silently produced by CDI.
- Persist AP invoice header and lines in one database transaction. Reads and mutations must be tenant-qualified and preserve company, ledger and fiscal-period scope.
- A persisted invoice ID cannot be reassigned to another tenant or accounting scope. A posted or cancelled invoice cannot be overwritten by a stale draft.
- Reconstitution must restore persisted lifecycle state without replaying registration/domain events.
- Keep the existing V5 AP schema compatible unless a reviewed migration proves a necessary schema change. Add Testcontainers coverage for restart-safe reconstitution, tenant isolation, scope collision, lifecycle persistence and rollback.
- AP authorization remains fail-closed until a deployment supplies a policy-backed adapter; durable persistence does not imply permission to enable AP writes.

## Reliability and security

- Scope all tenant-owned reads/writes and uniqueness constraints by tenant where appropriate.
- Enforce authorization at application boundaries; an identifier or tenant context is not authorization.
- Side-effecting commands require durable idempotency and explicit replay semantics.
- Use transactional outbox/inbox patterns where reliable event delivery is required. Do not emit duplicate financial events on a replay that caused no new ledger movement.
- Keep journal posting balanced and immutable after posting; corrections use explicit reversal/adjustment flows.
- Preserve currency, scale, rounding mode and effective-date semantics. Never use binary floating point for money.
- Keep audit actor, source reference, correlation/causation and revision data.
- Do not log credentials, payment secrets or sensitive provider payloads.

## Dependency and packaging rules

- Domain modules must not depend on REST, CDI, JDBC, brokers, cloud SDKs or provider SDKs.
- Application modules depend on domain contracts and ports.
- Infrastructure adapters implement ports and remain optional to consumers.
- Cross-repository consumers use published public contracts, never private packages or shared database tables.
- Avoid cyclic capability dependencies and duplicate ownership.
- The repository root Maven reactor is the canonical local build entry point.
- Do not add dependencies to the root aggregator merely to make them transitively available everywhere.

## Verification

- Add unit tests for domain invariants and state transitions.
- Add adapter/integration tests for persistence, callback verification, transaction boundaries and outbox behavior.
- Test tenant isolation, idempotency, replay, failure/retry and concurrent updates where applicable.
- Run the narrowest module tests, then `mvn -B -ntp verify` from the repository root.
- Report dependency-resolution or environment failures separately from code/test failures. Never claim unrun tests passed.
- For boundary changes, verify the complete dependency graph, Finance BOM membership and at least one clean consumer build.

## Pull requests

Explain ownership, behavior, data/event/API compatibility, security and tenant implications, tests run, and unresolved risks. Do not merge PRs or make destructive changes without explicit user authorization.


### Shared accounting ownership scope — M1.3a

- The canonical four-part accounting ownership tuple is `tech.kayys.numou.accounting.domain.scope.AccountingScope`: tenant, company, ledger and fiscal period.
- Capability-specific scope names may remain as compatibility wrappers, but must delegate tuple validation and equality data to `AccountingScope`; do not introduce another four-string scope record.
- A scope value is not authorization. Application services must resolve it from a trusted server-side context/policy. Never trust tenant, company, ledger or period values supplied by an untrusted request body.
- AR and AP persistence must qualify every read, update and uniqueness boundary by the complete scope. Do not retrofit scope onto legacy AR rows by assigning a default tenant/company/ledger/period.
- Do not remove compatibility wrappers until their public consumers have been inventoried and migrated.


### Full accounting scope resolution — M1.3b

- Application services that need ownership scope depend on `AccountingScopeProvider.requireScope()`, returning the canonical `AccountingScope`.
- The provider must resolve tenant, company, ledger and fiscal period from a verified server-side execution context and enforce authorization; it must fail closed for missing or inconsistent dimensions.
- Do not implement a CDI provider by combining tenant context with guessed/default company, primary ledger or inferred fiscal period.
- Reconcile `TenantContext` and `RequestContextHolder` through the shared Foundation context pipeline before adding another request-context abstraction.
- Do not migrate AR ID-only repository contracts until the complete trusted resolver exists; otherwise callers will fabricate scope or introduce unsafe fallbacks.


### Atomic immutable journal reversal — M1.2e

- Full reversal must delegate to `JournalPostingUnitOfWork.reverse(...)`; do not update balances, original journals, reversal journals or outbox rows through separate repository calls.
- A posted original journal remains `POSTED` and unchanged. Persist a new `POSTED` reversal journal linked to the original through `reversal_of_entry_id`.
- Require tenant, ledger, explicit accounting date and a stable idempotency key. Include correlation and causation IDs as trace metadata, not as substitutes for idempotency.
- Reuse `journal_posting_idempotency` with source type `journal-reversal`; exact retries return the canonical reversal ID, while a reused key with a different request fingerprint fails.
- Enforce one full reversal per original with a tenant/ledger-scoped database uniqueness constraint and self-reference foreign key. Historical duplicate or dangling links must fail the migration and be reconciled explicitly.
- The adapter transaction must reserve idempotency, lock/revalidate the original, lock an existing OPEN correction fiscal period, lock accounts in deterministic order, then persist balances, reversal journal and one versioned outbox event atomically.
- The reversal accounting date must be explicit and must never silently inherit the original posting date or bypass a missing/closed fiscal period.
- Do not mutate or save the original posted journal. Projection delivery remains asynchronous and outbox-driven.
- Test same-key replay, conflicting payload, different-key duplicate reversal, concurrency, cross-tenant/ledger isolation, missing/closed period, and rollback of every write boundary.


### Reversal approval domain lifecycle — M1.2e-e

- Use the Finance-owned `ReversalApproval` aggregate for accounting full-reversal maker-checker evidence; do not add a second generic workflow engine.
- Bind each request immutably to tenant, ledger, original journal ID + stable fingerprint, accounting date, reason, requester principal ID, policy version, request time and expiry.
- Principal IDs are opaque verified identifiers supplied by the adapter from Security context. Never derive them from caller-controlled `reversedBy`, `approvedBy`, usernames or display names.
- Enforce requester != approver in the aggregate; authorization eligibility remains a Security/policy adapter responsibility.
- The lifecycle is REQUESTED -> APPROVED -> CONSUMED, with terminal REJECTED, CANCELLED and EXPIRED states. A rejected/cancelled/expired/consumed approval cannot be reopened or reused.
- Approval consumption must validate the current original-journal fingerprint and record the canonical reversal ID exactly once.
- Preserve approval decision time separately from expiry time. Reconstitution must reject inconsistent persisted state.
- Do not enable the reversal REST endpoint until Security authorization, scoped approval persistence, single-transaction consumption, audit/outbox and concurrency/rollback tests are complete.
- Do not treat this domain-only milestone as production reversal authorization or claim transaction-level enforcement.


### Durable reversal approval persistence — M1.2e-f

- Persist Finance's `ReversalApproval` aggregate in tenant/ledger scope. Every read, update, unique key and journal foreign key must include both dimensions.
- Use a scoped idempotency key plus a canonical request fingerprint. Exact retries return the original approval ID; key reuse with a different fingerprint fails.
- Persist a monotonically increasing optimistic-lock version and append one immutable audit event per transition in the same database transaction.
- Approval event history is append-only. Never update or delete historical transition evidence through application repositories.
- Updates must compare the expected version and verify immutable request fields against the persisted row before changing lifecycle state.
- Actor IDs passed to persistence must be opaque principal IDs from verified Security context; persistence does not itself authenticate or authorize.
- Do not consume an approval through the generic repository update path. Consumption must be part of the same `JournalPostingUnitOfWork.reverse` transaction as journal, balance, idempotency and outbox writes.
- Keep public reversal/approval routes disabled until Security authorization and atomic consumption are implemented and tested.


### Accounting maker-checker posting — M1.6b

- Follow [ACCOUNTING-MAKER-CHECKER-REMEDIATION.md](docs/architecture/ACCOUNTING-MAKER-CHECKER-REMEDIATION.md) before changing journal submission, approval or posting.
- Never treat caller-provided `postedBy`, `submittedBy` or `approvedBy` strings as authenticated principal evidence.
- A canonical journal posting must not bypass a required approval state. Straight-through posting requires a trusted, versioned policy decision; missing policy/Security integration fails closed.
- Approval must be tenant/ledger scoped, enforce applicable separation of duties, and commit lifecycle/audit/outbox evidence atomically with the state transition.


### Atomic reversal approval consumption — M1.2e-g

- New application flows must use the approval-bound JournalPostingUnitOfWork.reverse overload. It must consume the scoped approved request in the same transaction as the reversal journal, account balances, source idempotency and outbox.
- Lock and validate the original journal and approval in tenant/ledger scope. Revalidate the original fingerprint, approval fingerprint, approved accounting date, expected version, APPROVED state and expiry under the transaction.
- The verified server-side approver principal must equal the approver persisted by the approval decision and must differ from the requester. A caller-supplied actor string is not authentication or authorization.
- An exact reversal retry is valid only when the idempotency record resolves to the same reversal already recorded as CONSUMED by the same approval.
- Append the CONSUMED lifecycle event and increment the approval version in the same transaction. Any journal, balance or outbox failure must roll back approval consumption and idempotency.
- Legacy reversal overloads are deprecated for source compatibility only. Do not add new callers; migrate and remove all legacy call sites before enabling public reversal routes.
- Public reversal routes remain disabled until verified Security context and policy authorization are wired at the application boundary and concurrency, replay, stale-version, expiry, wrong-principal and rollback tests pass.


### Accounting domain classification ownership

- Types referenced by core accounting aggregates belong in numou-accounting-domain, even when their semantics are introduced by an optional capability. Optional capabilities may provide policies, strategies and workflows over these types; the core domain must never depend on a capability artifact.
- ShariaContractType is a domain-level journal classification. The Islamic-finance capability consumes it from the accounting domain and must not redeclare or own a duplicate.


- Reversal database lock order is global: lock the original journal first, then reserve/lock the idempotency identity, then lock the approval, then fiscal period, then account rows in deterministic account-ID order. All old and new reversal paths must preserve this order to avoid lock inversion and deadlocks.


### Reversal approval application flow — M1.2e-h

- New reversal operations must use RequestReversalApprovalCommand, ApproveReversalApprovalCommand and ExecuteApprovedReversalCommand. Do not register or add callers for the deprecated unapproved ReverseJournalEntryCommand.
- Commands never carry authoritative requester, approver or executor IDs. Resolve identity and concrete tenant/ledger/journal permission through ReversalAuthorizationPort.
- ReversalAuthorizationPort and ReversalApprovalPolicyPort adapters must fail closed when verified Security context or a versioned Finance policy is unavailable.
- The policy adapter, not the caller, chooses the policy version and bounded approval TTL. Request idempotency fingerprints bind the original journal fingerprint, accounting date, reason, requester and policy version.
- Use the shared JournalEntryFingerprint domain contract in application and persistence code. Do not duplicate fingerprint serialization algorithms in adapters or services.
- Execute only when the approval is APPROVED, the caller is the persisted approver, the original journal remains POSTED and its fingerprint is unchanged. The journal posting unit of work remains the sole owner of atomic consumption and financial writes.
- Keep public reversal routes disabled until the real Security SPI adapter and versioned Finance policy adapter are implemented and verified.
