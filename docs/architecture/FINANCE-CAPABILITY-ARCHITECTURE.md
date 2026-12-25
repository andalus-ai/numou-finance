# Numou Finance Capability Architecture

**Status:** Baseline after repository extraction  
**Owner:** `andalus-ai/numou-finance`  
**Ecosystem authority:** Numou Core Domain Capability Matrix

## 1. Purpose

This document defines Finance ownership and the constraints for evolving the extracted repository. It is a target contract; each capability's production completeness must be established through implementation, migration, test and release evidence.

## 2. Capability ownership

| Capability | Finance owns | Explicitly does not own |
| --- | --- | --- |
| Accounting | Chart of accounts, journal, posting, fiscal periods, close, consolidation, financial statements and ledger integrity | Source-domain order, inventory or procurement lifecycle |
| Payment | Payment intent/execution, provider adapters, callback verification, refunds, reversals and payment status | Wallet balance, invoice lifecycle or journal posting |
| Wallet | Wallet accounts, balance policy, holds, immutable movements, restrictions and reconciliation | Payment-provider orchestration or consumer eligibility |
| Billing | Billing agreements, invoices, invoice lines, billing schedules and collection lifecycle | Revenue recognition policy or the source sale/service fact |
| AR/AP | Receivable/payable obligations, allocation, aging, collection and settlement scheduling | Customer/supplier identity master or purchasing lifecycle |
| Budget integration | Consumption of versioned budget references, authorization outcomes and commitment references through public contracts | Budget plans, versions, allocations, commitments, controls, forecasts, balances and availability decisions; these are owned by `andalus-ai/numou-budget` |
| Treasury | Cash position, liquidity forecast, cash pools, debt/investment and treasury operations | Bank/provider credentials outside secure adapters |
| Tax | Tax calculation/obligation/return contracts and jurisdictional rules | General ledger ownership or legal identity master |
| Subscription finance | Financial terms, billing coordination and subscription receivables | Generic subscription/product entitlement lifecycle where owned by another capability |
| Syirkah finance | Versioned financial agreements, capital positions, profit/loss allocation, distribution obligations, liability settlement and accounting integration | Canonical person/organization identity and generic membership |
| Common finance | Finance-specific currency/reporting/treasury contracts | A competing shared Foundation or Money primitive |

Budget is owned by the separate `andalus-ai/numou-budget` repository. Finance is a consumer of budget contracts only: it may retain references and apply an authorization outcome to a Finance-owned command, but must not calculate availability, own allocations or commitments, maintain budget balances, or persist a competing budget plan. The Budget repository is the source of truth for budget capability implementation and migration status.

## 3. Integration contracts

- Commerce, Supply Chain, Logistics, Workforce and other source capabilities own their business facts and publish stable references/events.
- Finance validates source references and creates financial obligations or executes financial commands through public application contracts.
- Budget authorization and commitment decisions are obtained from `andalus-ai/numou-budget` through versioned public contracts; Finance stores only the external reference and decision evidence needed for financial processing.
- Finance does not query another capability's private tables or reuse its persistence entities.
- In-process modular-monolith composition uses application ports. Distributed deployments use versioned APIs/events.
- Integration messages carry tenant, source reference/revision, event/schema version, event ID, actor, correlation/causation and idempotency data where applicable.
- Tenant identifiers are context, not authorization. Apply policy checks at command/query boundaries.

## 4. Financial invariants

1. Posted journals balance per ledger and currency and are not silently mutated.
2. Corrections are represented by explicit reversal/adjustment entries linked to the original posting.
3. Payment status, wallet movement, invoice status and journal posting have separate identifiers and state machines.
4. A payment callback is authenticated/verified, deduplicated and applied idempotently.
5. A replay that produces no new financial movement must not emit duplicate settlement/profit-distribution events.
6. Money calculations use exact decimal/integer representations with explicit currency scale and rounding policy.
7. Tenant scope is enforced in repository queries and database constraints, not merely inferred from request input.
8. Financial side effects and their outbox records commit atomically.
9. Contract revisions and calculation snapshots are immutable evidence for Syirkah distribution and settlement.
10. Effective dates, accounting periods and policy versions are explicit; historical calculations remain reproducible.

## 5. Dependency direction

```
Numou Core/Foundation (shared Money, tenant context, platform contracts)
                    |
                    v
Finance domain -> Finance application ports/use cases
                    |
          +---------+----------+
          v         v          v
      Persistence  REST/API   Messaging/provider adapters
```

Domain code must not depend on runtime or infrastructure frameworks. Consumer applications select adapters and composition modules according to deployment topology.

## 5.1 Enforced dependency boundaries

The CI domain-boundary audit inspects every POM reachable from the root
reactor. For production (compile/runtime) dependencies, modules whose
artifact ID identifies them as a domain module may not depend on framework,
persistence, transport, messaging or adapter artifacts. Test-scoped
dependencies are excluded so domain tests may use adapter fixtures.

Capability integration remains allowed through public application contracts
and explicit adapters. The policy is directional rather than a blanket ban
on all cross-capability references:

| Producer | Allowed integration direction | Must not become |
|---|---|---|
| Payment | Public payment API/application contracts; provider and persistence adapters at the edge | A wallet balance owner or accounting posting implementation |
| Wallet | Wallet domain/application contracts; persistence adapters at the edge | A payment-method/provider abstraction |
| Billing | Billing obligations/invoice contracts; explicit revenue-recognition handoff | An accounting recognition policy implementation |
| Tax | Tax calculation/filing contracts; explicit accounting posting integration | A general-ledger owner |
| Accounting | Stable source references and finance application contracts | The owner of source capability lifecycle data |

The current CI check is intentionally a first enforceable layer rule. It does
not yet prove all cross-capability edges are valid; the module inventory and
integration contracts remain the review surface for those edges. Expand the
automated rules only after the current dependency graph is verified, rather
than blocking legitimate adapter-level integrations by guessing at package
ownership.

## 5.2 Shared Core build inputs

Finance modules consume the Core-owned `tech.kayys.numou:numou-foundation`
artifact for neutral domain primitives such as Money. The Finance CI job
therefore checks out a pinned Core revision, installs the shared Maven parent
and framework aggregator metadata, then builds and installs the bounded
`core/foundation` reactor before verifying Finance. It deliberately does not
build the entire Core repository or copy Foundation source into Finance.

The pinned Core revision is an explicit build input and must be advanced
deliberately when Finance adopts a newer compatible Core contract. A clean
Finance build is not independent until these Foundation artifacts are
published to the configured package repository and CI verifies resolution
from that repository without a source checkout.

## 6. Repository modules

The current root reactor includes accounting, billing, common finance, payment, subscription, Syirkah, tax and wallet modules. The Finance BOM exists under `bom/` and must be included in the root reactor and validated against actual published artifacts before release. Budget is not owned by Finance and must not be added to the Finance reactor or BOM. Its canonical repository is `andalus-ai/numou-budget`; Finance may integrate through published public contracts only. Verify the Budget repository's own source inventory, build and release evidence there.

## 7. Treasury ownership and migration inventory

The repository currently contains two similarly named but materially different
areas. They must not be collapsed or deleted as if they were duplicate code:

| Current location | Actual responsibility observed in source | Target ownership / action |
|---|---|---|
| `accounting/numou-accounting-treasury` | Enterprise bank accounts, cash positions, payment batches, liquidity, FX exposure, cash pools, netting, debt and investment operations | Treasury capability owns operational state and workflows. Keep the current artifact as a compatibility boundary during migration; Accounting should retain only ledger mapping, posting and reconciliation integration. |
| `common/treasury/numou-treasury-domain` | Cash drawer sessions, cashier/register shifts, cash sales/refunds, cash-in/out movements and closing discrepancies | This is Cash Drawer / Till Management, not enterprise Treasury. Confirm its consumers and decide whether it belongs with POS/Commerce or remains a separately reusable cash-management capability. |
| `common/treasury/numou-treasury-application` | Open/close drawer commands and Z-report query contracts | Keep these use cases with the cash-drawer capability; do not treat them as liquidity or bank-treasury application services. |
| `common/treasury/numou-treasury-adapter` | REST endpoints for drawer sessions and Z-reports | Adapter belongs to the cash-drawer capability and should follow its eventual ownership. |

Observed dependency: `accounting/numou-accounting-application`
currently declares `numou-accounting-treasury`. The Accounting application
composition root is therefore the first consumer to migrate when treasury
operations are extracted. The common cash-drawer reactor is registered under
`common/`; its existence alone does not prove it is consumed by the
enterprise Treasury implementation.

Migration sequence:

1. Inventory all source imports, reactor edges, tests, API consumers, persistence tables and published artifact consumers for both trees.
2. Establish a canonical Treasury domain/application contract for bank, liquidity, cash position, cash pool, debt/investment and netting operations.
3. Move operational aggregates and use cases out of the Accounting package into Treasury, preserving identifiers, persistence compatibility and public artifact coordinates where required.
4. Keep Accounting-facing posting and reconciliation as explicit application ports/adapters; do not let Treasury write the ledger directly.
5. Separately decide the Cash Drawer capability's home with POS/Commerce owners. Do not merge till sessions into bank cash positions or liquidity forecasts.
6. Deprecate obsolete artifacts only after consumer migration and compatibility tests prove the replacement.

This is an ownership and inventory finding, not proof that all listed
operations are complete, durable or production-ready. The current source
contains in-memory treasury state and must not be described as production
persistence without separate evidence.

## 8. Extraction and release acceptance

A capability is accepted as migrated only when:

- Every source module, test, migration, resource and build descriptor has a source-to-target mapping.
- Parent/BOM/dependency artifacts resolve outside the former monorepo.
- A clean checkout can build without sibling-repository relative paths.
- Public contracts and package compatibility are documented.
- Tenant isolation, idempotency, replay, audit and outbox guarantees are tested.
- Persistence migrations are versioned and verified against supported databases.
- The capability BOM contains only real, owned, published artifacts.
- Consumers use the destination contracts and no longer rely on private Core source paths.
- CI proves build, tests, static checks and release packaging.

## 9. Known baseline gaps

The baseline statements below are checked against the current `main` branch as part of the M1 review. Keep this section synchronized with the actual repository rather than carrying forward extraction-era assumptions.

- The root POM now declares the shared `numou-framework` parent with an empty `relativePath`; the former `../core/framework/pom.xml` reference is not present in the current root POM.
- A root `AGENTS.md` exists and defines Finance contributor and agent rules.
- The root reactor includes `bom/`; the BOM is not merely an unregistered directory.
- The Finance BOM must still be checked against the actual reactor artifacts and published consumer artifacts. A passing local reactor audit does not prove publication or independent resolution.
- Budget ownership belongs to `andalus-ai/numou-budget`, not Finance. Do not restore Budget artifacts to the Finance BOM or add Budget implementation modules to this reactor. Finance integration must consume the separate capability's published contracts.
- The Accounting Application POM references `numou-document`; the artifact's availability and version compatibility must be proven by the clean Finance build and consumer CI.
- The Accounting Domain POM no longer declares a production dependency on `numou-accounting-islamic`. Islamic Finance remains available to the Accounting Application composition layer, which is the appropriate place to coordinate specialist policy with ledger-facing use cases. CI compilation and tests must confirm no hidden source dependency remains.
- The current `tax/numou-tax` POM declares Quarkus 3.24.2 while the root Finance POM declares Quarkus 4.0.2. This is a concrete platform-alignment gap.
- Enterprise Treasury operations are currently represented under `accounting/numou-accounting-treasury`, while `common/treasury/numou-treasury-*` is a separate cash-drawer/till-management capability. The names obscure the distinction; migration must preserve the cash-drawer use case and keep Accounting limited to ledger integration.
- `accounting/accounting-capabilities/numou-accounting-tax` and the standalone `tax/numou-tax*` capability coexist. Their calculation versus accounting-posting boundary must be enforced.
- The current M1 review has not executed Maven verification. Build and test status must be reported from CI or a real clean checkout; repository inspection alone is not build evidence.

These are migration and verification tasks, not reasons to introduce placeholder dependencies, copy Foundation source, or create duplicate capabilities.

## 10. M1 boundary decisions

See [FINANCE-BOUNDARY-DECISIONS.md](FINANCE-BOUNDARY-DECISIONS.md) for the detailed ownership contract.

The binding decisions are:

1. Core/Foundation is the only owner of neutral Money primitives.
2. Accounting owns ledger and posting; source and specialist capabilities integrate through application contracts.
3. Islamic Finance owns Islamic contract and allocation policy; Accounting owns ledger effects. Conventional Accounting Domain must not depend on Islamic implementation classes.
4. Treasury owns bank, cash-position, liquidity, pooling, netting, debt and investment operations; Accounting owns ledger mapping, posting and accounting reconciliation.
5. Tax owns jurisdictional tax rules, determination and calculation; Accounting Tax is limited to accounting classification and ledger mapping.
6. Document remains a separate capability and is consumed through stable references/contracts.
7. Cash-drawer/till sessions are distinct from enterprise Treasury. Their final home must be decided with POS/Commerce consumers before moving or renaming public artifacts.
8. Preserve artifact coordinates and persisted data compatibility until source, consumer, test and migration inventories support a staged change.

These decisions establish the target boundaries. They do not by themselves prove that the current implementation already satisfies them.
