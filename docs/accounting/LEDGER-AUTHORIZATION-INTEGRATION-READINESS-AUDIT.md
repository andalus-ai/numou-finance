# Ledger and reversal authorization integration readiness audit

## Decision

Consume Numou Security's public SPI from the Finance adapter only, after the Security artifacts are published and version-aligned. Do not copy Security classes, depend on Security adapter internals, or reconstruct a principal from actor strings.

Finance owns ledger identity, lifecycle, tenant/ledger resolution, accounting policy and journal data. Security owns verified identity and authorization decisions. Finance's PostgreSQL unit of work remains the owner of atomic financial persistence.

A caller-supplied ledger ID is a selector, not evidence of permission. A caller-supplied actor string is audit text at most, never an authenticated identity.

## Current Security source audit (main)

The earlier readiness note described several Security SPIs as proposals. That is now stale: the current `andalus-ai/numou-security` main source contains the following contracts.

### Verified principal context — available in source

- `CurrentPrincipalContextPort.current()` returns an optional `VerifiedPrincipalContext`.
- `CurrentPrincipalContextPort.require()` fails closed when no verified context exists.
- `VerifiedPrincipalContext` contains typed Security `Principal` and Foundation `TenantId`.
- `CurrentPrincipalContextAdapter` projects the already-authenticated request-scoped `CurrentSecurity`; it does not parse headers or tokens.

Finance must call this port from the adapter/runtime boundary. No Finance application/domain dependency on Security is required.

### Authorization — available in source

- `AuthorizationServicePort.authorize(AccessRequest)` returns `Uni<AccessDecision>`.
- `AccessRequest` carries typed principal, verified tenant, `ActionType`, resource type, resource ID and optional context.
- `AccessDecision.isAllowed()` is the allow check.
- `ResourceAuthorizationPort.evaluate(AccessRequest)` is the resource/instance-level policy evaluator.
- `ResourceTypeDefinitionProvider` and `ResourceTypeRegistryPort` provide capability-owned resource declarations.

The current `DefaultAuthorizationService` is stricter than the older audit described:
- a concrete resource ID always requires the resource evaluator;
- missing resource evaluator returns DENY;
- collection requests use the registered scope requirement when present;
- when no resource evaluator is available, the service returns DENY rather than falling back to RBAC-only allow.

This means Finance should authorize a concrete ledger resource ID and must not use an unscoped collection request to enumerate all ledgers.

### Remaining publication and composition gaps

Source availability is not the same as a consumable platform contract:
- Security SPI artifacts currently declare `0.1.0-SNAPSHOT`.
- Finance's root/BOM and `numou-accounting-adapter` do not currently declare `numou-security-spi`.
- The Finance adapter cannot safely add an unresolved sibling snapshot dependency until Security publishes the SPI artifact and the platform version/BOM is aligned.
- Runtime composition must include the Security adapter that supplies `CurrentPrincipalContextPort`, plus configured policy and resource evaluators. Missing beans/decisions must fail closed.
- Security's `AccessRequest` currently has a generic `ActionType.PERFORM`; action-specific semantics for reversal request, approval, override and consume must be explicit in the resource type/context and policy contract. Do not silently treat one generic `perform` grant as permission for every reversal operation.

## Finance source findings

### 1. Journal REST reads are not yet usable as authorized reads

`JournalEntryResource.listEntries()` calls unscoped `findAll()`; `getEntry()` calls unscoped `findById(id)`. The PostgreSQL adapter rejects unscoped methods, so these routes fail closed operationally but are not complete.

The repository interface's default scoped overloads currently call unscoped methods and filter in memory. That is not a production isolation guarantee. Replace these defaults with required scoped adapter implementations before enabling the endpoints.

Required:
- tenant and ledger predicates must be applied in SQL before rows are read;
- resolve the selected ledger under the verified tenant before authorization;
- authorize the concrete ledger resource ID;
- execute the journal query with the exact same tenant and ledger scope;
- list/detail/report/export/count/pagination paths must follow the same boundary.

### 2. Reversal endpoint remains intentionally disabled

The legacy `POST /{id}/reverse` request contains caller-supplied `reversedBy` and `reason` only. It cannot provide trusted principal context, tenant, ledger, explicit accounting date, idempotency key or approval evidence.

Keep the endpoint unavailable until:
- verified principal context is required;
- the original journal is loaded by verified tenant and ledger scope;
- a Security decision authorizes the exact reversal operation;
- Finance approval policy validates maker-checker evidence;
- the approval is consumed in the same PostgreSQL transaction as the reversal, balances and outbox.

Do not infer authorization from `reversedBy`, journal ownership, tenant membership, or possession of an ID.

## Target Finance adapter integration

### Dependency and composition

1. Publish `numou-security-spi` and its transitive public contracts from Security with a platform-aligned version.
2. Add the dependency only to `numou-accounting-adapter`; do not add it to Accounting domain/application.
3. Ensure the deployed composition includes Security's adapter implementation of `CurrentPrincipalContextPort` and the configured authorization/resource-policy providers.
4. Fail startup or deny requests when required Security providers are absent. Never provide an allow-all test/default CDI producer in production.

### Ledger authorization request

For a selected ledger:
1. Obtain `VerifiedPrincipalContext` from `CurrentPrincipalContextPort.require()`.
2. Resolve the ledger using Finance's tenant-scoped ledger source; cross-tenant and missing ledgers must be indistinguishable externally.
3. Construct `AccessRequest` from the verified principal and tenant, action `READ` (or the explicit mutation action), resource type `accounting-ledger`, and the resolved ledger ID as `resourceId`.
4. Require `AuthorizationServicePort.authorize(request)` to return `AccessDecision.isAllowed() == true`.
5. Query the journal repository with the exact verified tenant and authorized ledger ID.

Do not authorize an unverified caller-provided ledger ID and then execute an unscoped query.

### Reversal action vocabulary

Before runtime wiring, agree the policy contract for distinct operations:
- request reversal;
- approve reversal;
- reject reversal;
- privileged override;
- consume approved reversal.

The current Security `ActionType` is intentionally generic (`CREATE/READ/UPDATE/DELETE/PERFORM`). Finance must not pretend `PERFORM` alone expresses the complete maker-checker policy. Use a documented, stable resource/context contract or evolve the Security SPI additively if policy evaluation cannot distinguish these operations safely.

Security authorizes the principal and resource action. Finance still enforces:
- requester != approver;
- approval bound to the exact original journal, tenant, ledger, date and reason/fingerprint;
- approval single-use, unexpired and not revoked;
- overrides explicitly permitted and separately audited;
- immutable original journal, open fiscal period, durable idempotency and one-full-reversal database constraint.

## Required test matrix

### Security integration
- no verified principal context denies before Finance repository access;
- verified tenant cannot be overridden by request data;
- missing authorization/resource evaluator denies;
- a principal allowed on ledger A is denied on ledger B;
- cross-tenant ledger ID is indistinguishable from nonexistent;
- operation-specific reversal permissions cannot be collapsed into generic tenant membership.

### Finance and transaction boundary
- ledger resolution is tenant-scoped;
- authorization happens before journal/report/export retrieval;
- SQL reads always include tenant and ledger predicates;
- maker cannot approve own reversal;
- approval bound to another journal/date/tenant/ledger/fingerprint is rejected;
- approval consumption and reversal journal/balances/outbox commit or roll back together;
- concurrent approval consumption yields one reversal;
- exact idempotent replay returns the same reversal ID without duplicate ledger effects or events;
- original posted journal remains immutable.

## Non-goals

- No duplicate Security principal, RBAC, ABAC or token implementation in Finance.
- No Finance dependency on Security adapter internals.
- No direct Finance writes to Security persistence.
- No use of physical access-control capabilities for accounting application permissions.
- No re-enabling unscoped journal reads or the legacy reversal endpoint to work around missing authorization context.

## Verification status

This is a source-backed readiness update. The Security SPI types and current authorization behavior were inspected in `andalus-ai/numou-security` main. Finance does not yet consume the Security SPI; no Java runtime integration or Maven tests are claimed by this document. The next runtime step is blocked on publishing/version-aligning the Security SPI and confirming operation-specific reversal policy semantics.
