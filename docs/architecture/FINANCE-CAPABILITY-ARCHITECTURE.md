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
| Budget | Budget plans, versions, allocations, commitments, controls and availability checks | Purchase orders, spend execution, payment and ledger posting |
| Treasury | Cash position, liquidity forecast, cash pools, debt/investment and treasury operations | Bank/provider credentials outside secure adapters |
| Tax | Tax calculation/obligation/return contracts and jurisdictional rules | General ledger ownership or legal identity master |
| Subscription finance | Financial terms, billing coordination and subscription receivables | Generic subscription/product entitlement lifecycle where owned by another capability |
| Syirkah finance | Versioned financial agreements, capital positions, profit/loss allocation, distribution obligations, liability settlement and accounting integration | Canonical person/organization identity and generic membership |
| Common finance | Finance-specific currency/reporting/treasury contracts | A competing shared Foundation or Money primitive |

Budget source ownership is Finance even when a dedicated repository name or staged directory exists elsewhere. Migration must follow the Core ownership matrix and must not create two authoritative implementations.

## 3. Integration contracts

- Commerce, Supply Chain, Logistics, Workforce and other source capabilities own their business facts and publish stable references/events.
- Finance validates the source reference and creates financial obligations or executes financial commands through public application contracts.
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

```text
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

The current root reactor includes accounting, billing, common finance, payment, subscription, Syirkah, tax and wallet modules. The Finance BOM exists under `bom/` and must be included in the root reactor and validated against actual published artifacts before release. Budget is an owned capability but is not currently present in the repository tree; do not add placeholder modules or claim it has migrated until its source inventory and transfer are verified.

## 7. Extraction and release acceptance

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

## 8. Known baseline gaps

- The root POM currently references the former Core reactor through `../core/framework/pom.xml`; this is invalid after repository separation.
- Root `README.md`, finance-specific `AGENTS.md` and repository CI were absent at the audited baseline.
- The `bom/` directory exists but is not currently a root reactor module.
- The Finance BOM currently lists budget artifacts although no budget source module is present in this repository tree; those entries must be reconciled before release.
- Maven build/release cannot be called independent until the shared parent is published and the full dependency graph resolves from a clean checkout.

These are migration blockers, not reasons to introduce placeholder dependencies or duplicate Foundation.
