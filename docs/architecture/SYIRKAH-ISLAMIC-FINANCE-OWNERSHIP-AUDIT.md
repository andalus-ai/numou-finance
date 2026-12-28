# Syirkah and Islamic Finance Source Ownership Audit

**Date:** 2026-12-28  
**Repository:** `andalus-ai/numou-finance`  
**Scope:** Maven dependency direction, domain ownership, bridge semantics, persistence evidence and documented maturity.  
**Verification status:** GitHub source/POM/migration inspection only. Maven, unit tests and PostgreSQL integration tests were not run in this authoring session.

## 1. Executive decision

Keep both existing module families in `numou-finance` for now, but give them distinct responsibilities:

- **Islamic Finance domain** owns approved Syirkah agreement terms, versioned policy references, profit/loss calculation rules and immutable calculation snapshots.
- **Syirkah ledger** owns the financial position ledger: partner capital movements, close application, retained/distributed profit movements, liability movements, corrections, liquidation and replay-safe financial history.
- **Accounting** owns journal entries, posting, ledgers and fiscal periods. Syirkah requests posting through an Accounting port; it must not maintain a competing general ledger.
- **Partnership** owns generic party participation and collaboration lifecycle. Finance consumes stable party/partnership references; it does not become the identity or generic partnership registry.
- **Business Closing** owns generic close orchestration and period governance. Finance/Syirkah owns the financial result and ledger consequences of a close.

Do not create a second standalone `numou-syirkah` repository or delete either existing module. The overlap must be resolved through a compatibility-preserving contract and persistence migration.

## 2. Observed Maven structure

### Islamic Finance

Source root: `accounting/accounting-capabilities/numou-accounting-islamic`

- Artifact: `numou-accounting-islamic`.
- POM dependencies: `numou-foundation`, `numou-accounting-domain`; JUnit is test-only.
- Observed domain types include `SyirkahContract`, immutable `SyirkahContractVersion`, `SyirkahPartyTerms`, `ProfitSharingRatio`, `FinancialResult`, `CapitalPosition`, `LossClassification`, `SyirkahCalculationEngine`, `SyirkahCalculationSnapshot`, `PartnerAllocation`, and `PartnerDistributionObligation`.
- Contract versions retain effective dates, currency/scale, loss allocation mode, policy ID/version, policy approval reference, agreement evidence, approver and parties.
- Calculation snapshots retain contract/version, period, net result, result type, loss classification, policy ID/version, allocations, evidence IDs and a SHA-256 content hash.
- The calculation engine is deterministic and explicitly avoids journal posting and partner-negligence determination.

### Syirkah ledger

Source root: `syirkah/`

| Artifact | Responsibility observed |
|---|---|
| `numou-syirkah-domain` | Syirkah aggregate, its own contract/akad model, capital and partner movements, allocation, close snapshots, correction, liability, liquidation and integrity checks |
| `numou-syirkah-application` | Commands, use cases and ports for repository, posting, approvals, outbox, lifecycle, transactions and operations |
| `numou-syirkah-adapter` | In-memory and JDBC adapters, bridge to Islamic business results, Accounting journal bridge, Flyway migrations |
| `numou-syirkah-rest` | REST API composition, request-context integration, role checks and OpenAPI contract |

The ledger's domain has its own `SyirkahContract`, `ProfitLossAllocator`, `ProfitSharingRatio`, `FinancialResult`, `ShariaRuleCatalog`, akad formation checks and lifecycle rules. This is a second contract/calculation model, not just a movement ledger.

### Earlier Accounting close integration

The older Accounting tree also contains:

- `accounting/numou-accounting-application/.../SyirkahCloseOperations` and `SyirkahCloseOrchestrator`, which define result, allocation, approval and distribution stages for a generic financial close cycle.
- Migrations `V10__syirkah_accounting.sql` through `V13__syirkah_mufawadah_type.sql`, defining contract/version, party, business result, calculation snapshot, distribution obligation, settlement and audit tables.
- The close orchestrator requires durable operation references and a posted journal reference before completing the distribution task.

These artifacts are a historical/parallel implementation surface. Their active consumers and persistence adapters must be inventoried before any deprecation or migration.

## 3. Dependency finding and correction

The source POMs show:

- `numou-accounting-domain` depends on Foundation and Accounting Multitenancy; it does **not** declare an Islamic Finance dependency.
- `numou-accounting-islamic` depends on Foundation and Accounting Domain. This is the intended direction for shared neutral accounting primitives.
- `BusinessResultBridge` imports `SyirkahBusinessResult` from the Islamic Finance artifact, but `numou-syirkah-adapter` did not declare `numou-accounting-islamic` directly.

The adapter POM has now been updated on this branch to declare `numou-accounting-islamic` explicitly. This keeps the dependency at the composition/adapter edge; do not add it to Accounting Domain.

**Not yet verified:** the full Maven reactor has not been compiled after the POM change. The dependency correction is therefore committed as a source-level fix, not marked build-verified.

## 4. Duplicate state and calculation risk

The current `BusinessResultBridge` accepts `SyirkahBusinessResult`, then:

1. maps revenue/direct/operating/other costs into the ledger's separate `FinancialResult`;
2. creates a `ClosePeriod` command;
3. derives deterministic ledger and close identifiers.

However, it does not pass through the Islamic Finance `SyirkahCalculationSnapshot`. In the conversion, it also drops the source result's `contractVersion` and `evidenceReference`. The ledger then uses its own contract and allocation logic when processing the close.

This creates several risks:

- the same business period may be allocated twice under two different policy/contract models;
- the Islamic Finance policy version and calculation content hash may not be bound to the ledger close;
- the ledger's akad version may diverge from the Islamic Finance contract version;
- evidence references can be lost at the bridge;
- corrections/replays may reproduce a different allocation if either contract history changes independently.

A deterministic ID prevents duplicate identity creation; it does not prove that the two calculations or contract versions are semantically identical.

## 5. Canonical target contract

Do this in stages; preserve all existing records and public APIs during transition.

### 5.1 Canonical agreement and calculation

Islamic Finance should provide an immutable approved result contract containing at least:

- tenant/company and canonical agreement/contract reference;
- contract version and effective period;
- policy ID, policy version and approval evidence;
- calculation ID, content hash and result type;
- period, currency, scale and exact net result;
- per-party allocation lines with stable Party references;
- source evidence references and calculation provenance;
- explicit review-required state when responsibility or policy prevents automatic allocation.

The existing `SyirkahCalculationSnapshot` is a strong domain artifact, but durable application persistence, approval and retrieval must be confirmed against the active source tree before it is treated as the production contract.

### 5.2 Ledger application

Syirkah ledger should accept the approved calculation snapshot/reference and:

- validate tenant, agreement, contract version, currency, period and content hash;
- bind the close to the immutable calculation ID/hash and evidence references;
- translate approved allocations into append-only partner movements;
- apply retained/distributed disposition and liability settlement as separate lifecycle commands;
- preserve the exact source calculation reference through correction and replay;
- refuse automatic allocation for `RESPONSIBILITY_REVIEW_REQUIRED` or `POLICY_REVIEW_REQUIRED`.

The ledger may retain an immutable terms snapshot for historical verification, but should not independently own a second mutable authoritative agreement or a second Sharia calculation policy. A migration adapter may continue to interpret legacy ledger contracts until all records and consumers are reconciled.

### 5.3 Accounting and payment

- Accounting posting remains behind a single tenant/ledger-scoped transactional posting use case.
- A calculated allocation is not a journal, receivable or payment.
- Distribution approval, journal posting and external cash/payment settlement are distinct states and must have separate durable references.
- No REST endpoint should report distribution as paid merely because an allocation or journal was approved.

## 6. Persistence inventory and unresolved mapping

Two persistence families are visible:

**Ledger tables** (Syirkah adapter migrations):
- `syirkah_ledger`
- `syirkah_ledger_contract`
- `syirkah_ledger_movement`
- `syirkah_ledger_close`
- `syirkah_ledger_journal_posting`
- `syirkah_ledger_approval`
- `syirkah_ledger_outbox`
- `syirkah_ledger_akad_formation`
- `syirkah_ledger_lifecycle`
- staff and trading extension tables

These use tenant RLS, append-only triggers for historical records, hash-chain checks and idempotency constraints as described in the migration source.

**Earlier Accounting tables** (Accounting adapter migrations):
- `syirkah_contract`
- `syirkah_contract_version`
- `syirkah_contract_party`
- `syirkah_business_result`
- `syirkah_calculation_snapshot`
- `syirkah_distribution_obligation`
- `syirkah_distribution_settlement`
- `syirkah_audit_event`
- `syirkah_command_idempotency`

The schemas use different tenant/company key conventions and different aggregate identities. Do not merge or rename tables based on their shared `syirkah_*` prefix. Before migration, map each table to its repository, adapter, active consumers, retention policy, unique constraints, row-level security, and migration ownership.

The current repository tree does not make the active Accounting-side persistence adapter for these older tables obvious by Syirkah-specific filename. The implementation-status document claims application and persistence behavior; verify generic repository/DAO names and actual runtime wiring before treating that claim as confirmed.

## 7. Documentation corrections made on this branch

- Declared the missing direct Islamic Finance dependency in `numou-syirkah-adapter`.
- Corrected the Syirkah README's stale statement that no JDBC repository exists; it now distinguishes plain JDBC from Panache and clearly states that current integration tests still require a fresh run.
- Corrected stale claims about unsupported historical close correction, asset-by-asset liquidation and in-memory-only approvals.
- Corrected the Finance boundary document: the actual current POM direction is Islamic Finance → Accounting Domain; the concrete undeclared dependency is Syirkah Adapter → Islamic Finance.

## 8. Required next verification

1. Run `python3 scripts/verify-finance-reactor.py`.
2. Run `python3 scripts/verify-finance-domain-boundaries.py`.
3. Run the focused Maven tests for Islamic Finance and Syirkah adapter, then the full Finance `mvn -B -ntp verify` reactor.
4. Run PostgreSQL integration tests with a non-superuser, non-BYPASSRLS role and the documented environment variables.
5. Trace all Accounting-side generic persistence/repository classes and consumers of the V10–V13 tables.
6. Add a bridge regression test that proves contract version, policy version, calculation hash and evidence references survive into the ledger close.
7. Design an idempotent, tenant/company-aware reconciliation/migration report between the legacy Accounting tables and the Syirkah ledger tables.
8. Only after the above, propose removal/deprecation of duplicate contract and calculation ownership.

## 9. Sharia review boundary

The current Syirkah rule catalog explicitly states that it is an implementation trace of one book, not a fatwa, and records unresolved adviser sign-off points. Keep those controls. Do not generalize the current Hanafi-specific mufawadhah rule or other interpretations as universal. Policies must be explicit, versioned, effective-dated and approved by qualified reviewers for their configured applicability.
