# Accounting Source Audit — Pass 1

**Baseline:** `main` (tree inspected during this audit).  
**Scope:** Accounting reactor, its nine direct modules and nine nested capability modules.  
**Purpose:** Record source-backed findings before moving or deleting code.

This is a source inspection, not a completed behavioral or migration audit. Similar names are not treated as proof of duplicate ownership.

## 1. Reactor inventory

The direct modules in `accounting/pom.xml` are:
- `accounting-capabilities`
- `numou-accounting-domain`
- `numou-accounting-application`
- `numou-accounting-payables`
- `numou-accounting-receivables`
- `numou-accounting-consolidation`
- `numou-accounting-treasury`
- `numou-accounting-governance`
- `numou-accounting-adapter`

The `accounting-capabilities` aggregator contains Islamic, MDM, Multitenancy, Report, Workflow, Tax, Cost, Currency and Compliance.

A further `numou-accounting-local-integrations/pom.xml` exists, but `numou-accounting-local-integrations` is **not included** in the direct reactor modules. Its POM depends on Project, Budget and Inventory application/adapter modules. Decide whether it is intentionally standalone, profile-only, or accidentally omitted.

## 2. Source inventory

Production Java and test-file counts from the current source tree:

| Module | Production Java | Test files |
|---|---:|---:|
| Domain | 57 | 4 |
| Application | 126 | 23 |
| Payables | 19 | 3 |
| Receivables | 19 | 2 |
| Consolidation | 14 | 2 |
| Treasury | 5 | 1 |
| Governance | 68 | 7 |
| Adapter | 35 | 20 |
| Capability: Islamic | 20 | 1 |
| Capability: MDM | 6 | 1 |
| Capability: Multitenancy | 2 | 0 |
| Capability: Report | 7 | 0 |
| Capability: Workflow | 18 | 0 |
| Capability: Tax | 7 | 1 |
| Capability: Cost | 8 | 1 |
| Capability: Currency | 8 | 1 |
| Capability: Compliance | 7 | 1 |

These are file counts, not coverage percentages or proof of behavior. The zero-test capability modules and the small Treasury test surface need validation.

## 3. Confirmed overlaps and ownership defects

### 3.1 Two customer-invoice aggregates

Evidence:
- `accounting/numou-accounting-domain/src/main/java/tech/kayys/numou/accounting/domain/model/Invoice.java`
- `accounting/numou-accounting-receivables/src/main/java/tech/kayys/numou/accounting/domain/ar/CustomerInvoice.java`

Both represent customer invoices with line items, currency, totals and a draft-to-issued/posted lifecycle. But their representations differ: the general Accounting Invoice uses Foundation `Money`/`Currency`, `InvoiceId` and embedded payment records; AR CustomerInvoice uses `BigDecimal` plus currency string, a separate AR ID, outstanding balance and AR-specific domain events.

This is a confirmed overlapping invoice concept and competing monetary/identity representation. Exact equivalence of lifecycle semantics is not yet proven.

Further evidence:
- `numou-accounting-application/.../application/api/InvoiceService.java` declares broad invoice create/send/payment/refund/write-off/cancel/PDF APIs.
- `numou-accounting-adapter/.../interfaces/rest/InvoiceResource.java` explicitly says the API has no implementation and gates the resource behind `numou.accounting.invoice-api.enabled=false`.
- The working AR REST resource is `AccountsReceivableResource`, wired to AR services and CustomerInvoice.

**Action:** Trace REST endpoints, clients, repository adapters, database tables/migrations, event consumers and tests. Decide whether the general Invoice API is dead/legacy or a genuinely distinct Billing document. Do not merge until that distinction is explicit.

### 3.2 Two AR application-service paths

Evidence:
- `numou-accounting-application/.../application/ar/ArInvoiceService.java`
- `numou-accounting-receivables/.../receivables/application/InvoiceService.java`
- `numou-accounting-adapter/.../interfaces/rest/AccountsReceivableResource.java`

Both orchestrate registration, posting and cancellation of the same CustomerInvoice aggregate. The REST adapter injects both and chooses one based on whether the Receivables service is present.

**Assessment:** Confirmed duplicate orchestration paths for one AR aggregate, not just similar names.

**Action:** Receivables should own its use cases and repository port. Keep one service path; migrate CDI wiring, tests and persistence before removing the fallback. The shared Accounting Application should not own a second AR service.

### 3.3 Duplicate customer identifiers

Evidence:
- `numou-accounting-domain/.../domain/identifier/CustomerId.java`: UUID-backed Foundation DomainId.
- `numou-accounting-receivables/.../domain/ar/CustomerId.java`: String-backed value object; its comment says customer identity is owned by CRM/MDM.

**Assessment:** Confirmed duplicate semantic ID with incompatible representations.

**Action:** Define one canonical external Party/Customer reference aligned with the owning Numou capability. Accounting should reference, not re-own, the customer aggregate. Do not assume UUID is universally correct; use an explicit compatibility conversion if existing IDs require it.

### 3.4 Two ConsolidationRun aggregates

Evidence:
- `numou-accounting-consolidation/.../accounting/consolidation/ConsolidationRun.java`
- `numou-accounting-consolidation/.../domain/consolidation/ConsolidationRun.java`

Both are mutable consolidation lifecycle aggregates. One stores a trial-balance map and eliminations; the other carries tenant, consolidation-ledger and fiscal-period references plus elimination entries.

**Assessment:** Confirmed duplicate aggregate concept in one module; possibly two generations, but no explicit distinction is documented.

**Action:** Choose one canonical aggregate. If the other is an execution DTO/snapshot, rename and make its role explicit. Preserve tenant, ledger, period, elimination and publication invariants.

### 3.5 Application module owns too many capabilities

Evidence: `numou-accounting-application/pom.xml` directly depends on Domain, Payables, Receivables, Consolidation, Treasury, Islamic, MDM, Multitenancy, Report, Workflow, Tax, Cost, Currency, Compliance, Document and Foundation Application. Its source packages include AP, AR, Islamic, Tax, Treasury, Compliance, Consolidation and Workflow.

**Assessment:** Confirmed high coupling and mixed ownership. Application is not a thin Accounting-core use-case layer; it is also a central capability composition and implementation module.

**Action:** Build a class-level consumer map before moving code. AP/AR use cases should be owned by their capabilities. Cross-capability orchestration should use explicit ports/events or a composition boundary. Do not mechanically move classes by package name.

### 3.6 Governance contains Plant Maintenance

Evidence:
- `numou-accounting-governance/pom.xml` describes Governance, Risk, Compliance, Internal Audit, Legal, Quality and Plant Maintenance.
- Its source includes MaintenanceService, MaintenanceWorkOrder, MaintenanceSchedule, MaintenancePlan, MeterReading, WorkOrderPart and WorkOrderLabor.

**Assessment:** Confirmed ownership mismatch. Work orders, preventive schedules, meter readings, labor and parts are operational asset-maintenance concepts. They may produce cost/journal events, but that does not make their lifecycle Accounting Governance.

**Action:** Identify the owning Asset/Maintenance capability. Move/delegate operational behavior only after consumer and persistence migration. Accounting should retain accounting integration, not maintenance lifecycle ownership.

### 3.7 Tax capability vs Application implementation

Evidence:
- `accounting-capabilities/numou-accounting-tax` owns TaxTransaction and TaxReturn domain types.
- `numou-accounting-application/.../application/tax/TaxService.java` implements calculation, transaction storage and return compilation using in-memory collections.
- Application depends on the Tax capability.

**Assessment:** Strong duplication/ownership split: domain types live in Tax capability while application behavior lives in central Application. The inspected service uses process-local state and a fixed 4-decimal HALF_UP calculation; it does not demonstrate jurisdictional rules, effective dates, policy versioning, durable obligations or tenant scoping.

**Action:** Tax capability should own tax determination/calculation and return use cases. Accounting consumes tax results and owns account mapping/posting. Compare with the separate top-level `tax/numou-tax-*` modules before consolidating to avoid a third tax implementation.

### 3.8 Treasury: similar name is not proof of duplicate domain

Evidence:
- Accounting Treasury contains BankAccount, PaymentBatch, CashPosition and TreasuryService.
- `common/treasury/numou-treasury-application` service inspected here exposes drawer sessions and Z-reports.

**Assessment:** The inspected common Treasury API is POS cash-drawer/session functionality, not enterprise bank/liquidity treasury. The shared word Treasury is not proof of duplicate ownership.

**Action:** Keep POS drawer and enterprise Treasury distinct. Compare Accounting Treasury with any enterprise Treasury capability, not the drawer-session API. Consider renaming the POS module to Cash Drawer/Cash Management only if its wider contract confirms that scope.

## 4. Dependency graph findings

- `numou-accounting-domain` depends on `numou-accounting-islamic` and `numou-accounting-multitenancy`. Core Domain should not depend on specialized implementation capabilities. Replace with neutral primitives/contracts or invert dependencies after import analysis.
- `numou-accounting-application` depends on nearly every capability plus AP/AR/Consolidation/Treasury implementations. This centralizes composition and blurs capability ownership.
- `numou-accounting-adapter` depends on Application and directly on AP, AR, Consolidation, Treasury and Governance. Runtime composition is spread across the adapter and central Application.
- `numou-accounting-compliance` depends on Domain and Islamic. This may be a legitimate policy integration, but the dependency direction must be explicit.
- `numou-accounting-report` depends on Domain. This can be valid for projections, provided reporting does not become a dependency of the core.

Target logical direction (not a mandate to create modules):

```text
Foundation primitives
        ↑
Accounting Domain (ledger, journal, period, posting invariants)
        ↑
Capability-owned application/use-case ports
        ↑
Adapters / runtime composition
```

Specialized capabilities may depend on neutral Accounting contracts. Core Domain must not depend on specialized capability implementations. Cross-capability workflows should coordinate through ports/events, not compile-time implementation dependencies.

## 5. Prioritized correction sequence

1. Resolve invoice ownership; retire the disabled/unimplemented general Invoice API or prove and rename it as a distinct concept.
2. Consolidate AR orchestration into one Receivables-owned service and repository contract.
3. Canonicalize customer/party references against the owning Party/Customer capability.
4. Consolidate the two ConsolidationRun aggregates.
5. Move operational Maintenance ownership out of Accounting Governance after consumer and persistence migration.
6. Move Tax application behavior into the Tax capability and align it with separate `numou-tax-*` modules.
7. Redesign Application dependencies and replace direct capability implementation dependencies with ports/events.
8. Resolve whether `numou-accounting-local-integrations` is intentionally excluded from the reactor.
9. Add architecture tests for allowed dependencies, plus posting balance, idempotency, tenant scoping, period locking and event replay tests.

## 6. Not yet proven / remaining audit work

This pass has not completed:
- full import/call-site graph for all Accounting production classes;
- downstream consumer search outside this repository;
- database migration/table ownership and schema compatibility review;
- event schema, consumer and outbox ownership review;
- full AP/AR parity and invoice lifecycle comparison;
- Accounting Treasury overlap against enterprise Treasury modules;
- tax overlap with top-level `tax/numou-tax-*` and other tax modules;
- runtime CDI graph and persistence adapter selection;
- Maven test execution or coverage report.

No source classes or dependencies were deleted in this pass. Code changes must follow the ownership decisions and migration map.
