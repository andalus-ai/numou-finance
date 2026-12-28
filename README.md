# Numou Finance

Numou Finance is the owner of reusable financial business capabilities in the Numou ecosystem. It can be composed into a standalone finance service, a modular-monolith application, or distributed services without duplicating financial invariants.

## Ownership

Finance owns:

- Accounting: chart of accounts, journals, posting, fiscal periods, close, consolidation and financial reporting.
- Payment: payment intents and execution, provider integrations, callbacks, refunds, reversals and payment lifecycle.
- Wallet: financial accounts, holds, immutable movements, balance policy and reconciliation.
- Billing and receivables/payables: invoices, obligations, allocation, collection and settlement scheduling.
- Treasury, tax, subscription finance and settlement.
- Syirkah integration: tenant/ledger-scoped journal posting, accounting close and payment execution contracts consumed by the separate `numou-syirkah` capability. The current `syirkah/` source family is transitional and will be consolidated into that repository after source, consumer and data migration gates pass.

Finance does not own Budget, commerce orders, procurement facts, customer/person identity, tenant lifecycle, authentication policy or source-domain earning eligibility.

## Non-negotiable boundaries

- Payment execution is not accounting posting.
- Wallet balance/movement is not a payment status or a journal entry.
- Billing/invoicing is not revenue recognition.
- Budget is owned by the separate `andalus-ai/numou-budget` capability. Finance consumes versioned budget references and authorization/commitment outcomes; it does not own budget plans, allocations, commitments, controls, forecasts, balances or availability decisions.
- A successful payment does not prove that a journal was posted.
- A source capability owns the commercial/service fact; Finance owns the resulting financial obligation and posting.
- Keep shared `Money` primitives in Numou Core/Foundation. Do not introduce a competing Money implementation here.
- Preserve tenant scope, actor/correlation context, durable idempotency, auditability and transactional outbox/inbox behavior for side effects.

## Repository layout

| Area | Responsibility |
| --- | --- |
| `accounting/` | Ledger, journals, AR/AP, reporting, governance and consolidation |
| `payment/` | Payment contracts, orchestration, processors and persistence adapters |
| `wallet/` | Wallet SPI, domain, application and adapters |
| `billing/` | Billing core and industry extensions |
| `syirkah/` | Transitional Syirkah source implementation pending consolidation into `andalus-ai/numou-syirkah`; Finance retains Accounting posting and payment execution contracts |
| `tax/` | Tax capability |
| `subscription/` | Subscription lifecycle and finance integration |
| `common/` | Finance-owned shared capabilities only; not a second Foundation |
| `bom/` | Consumer dependency/version alignment |

The repository is being hardened after extraction. A directory or artifact is not evidence of a complete or independently releasable capability. Track source migration, dependency publication, tests, migrations and consumer compatibility explicitly.

## Build

Requires JDK 21 and Maven 3.9+.

```bash
mvn -B -ntp verify
```

The root Maven reactor is the supported repository build entry point. The shared `tech.kayys.numou:numou-framework` parent must be available from the configured Maven repository; it is intentionally resolved as an external artifact rather than through a relative path into the former monorepo.

## Integration

Consumers must use published public domain/application contracts or versioned API/event contracts. Do not depend on private implementation packages, persistence entities or Finance database tables. Keep adapters optional so domain/application modules remain infrastructure-neutral.

Cross-capability commands/events should include tenant, actor, source/aggregate reference and revision, event/schema version, idempotency key, correlation and causation identifiers as appropriate.

## Architecture and contribution

Read [AGENTS.md](AGENTS.md) before making changes. See the [Syirkah and Islamic Finance ownership audit](docs/architecture/SYIRKAH-ISLAMIC-FINANCE-OWNERSHIP-AUDIT.md) for the current source-level boundary findings and migration sequence. See [Finance capability architecture](docs/architecture/FINANCE-CAPABILITY-ARCHITECTURE.md) for ownership, dependency and release rules, [Finance boundary decisions](docs/architecture/FINANCE-BOUNDARY-DECISIONS.md) for the M1 Money/Accounting/Islamic Finance/Treasury/Tax/Document contracts, and the [Maven module inventory](docs/architecture/FINANCE-MAVEN-MODULE-INVENTORY.md) for reactor/BOM coverage and explicitly parked extraction gaps. Follow the Numou Core [Domain Capability Matrix](https://github.com/andalus-ai/numu/blob/main/docs/architecture/DOMAIN-CAPABILITY-MATRIX.md) for ecosystem ownership.

Do not move/delete source or claim a migration complete without source-to-target inventory and independent build/test evidence.
