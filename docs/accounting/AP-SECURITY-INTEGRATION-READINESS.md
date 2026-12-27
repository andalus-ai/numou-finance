# Accounts Payable Security Integration Readiness

**Status: public REST disabled; Security integration not yet composed.**

## Source-backed current state

- `ApInvoiceService` requires an `ApRequestContextProvider` and an
  `ApInvoiceAuthorizationPort`. It obtains the context before every operation,
  scopes repository reads by the context tenant, and invokes the authorization
  port for REGISTER, POST, CANCEL and READ.
- `ApRequestContext` stores string tenant and actor identifiers. Its constructor
  validates non-blank values but cannot prove that either value came from an
  authenticated principal.
- The adapter contains a deny-by-default `ApInvoiceAuthorizationPort`, which
  rejects every operation when no deployment policy adapter replaces it.
- Before this change there was no concrete CDI bean implementing
  `ApRequestContextProvider`, although `AccountingServiceProducer` requires
  one to construct `ApInvoiceService`. This leaves runtime composition
  incomplete and can prevent a CDI application from starting.
- `AccountsPayableResource` exposed register, post and get-by-ID routes. It
  accepted company, ledger and period selectors from the registration payload.
  Those selectors are not authorization evidence.
- The AP service also exposes cancel internally, but the inspected REST resource
  does not expose a cancel route.

## Security SPI contract verified in Numou Security

The Security repository provides:

- `CurrentPrincipalContextPort.current()/require()` for the current verified
  principal and tenant context.
- `VerifiedPrincipalContext` containing a typed Security `Principal` and
  Foundation `TenantId`.
- `AuthorizationServicePort.authorize(AccessRequest)` returning a Mutiny
  `Uni<AccessDecision>`.
- `AccessRequest` requires typed principal, tenant, action, resource type and
  optional resource identifier/context.
- `ActionType` currently provides generic CREATE, READ, UPDATE, DELETE and
  PERFORM. AP POST and CANCEL therefore need an explicit, reviewable action
  mapping/context convention; do not silently collapse them into indistinguishable
  permissions.

## Why the Security adapter is not added in this milestone

- Finance currently does not declare `numou-security-spi` as a dependency.
- The Security SPI and Finance artifacts are independently versioned
  `0.1.0-SNAPSHOT`; a compile-time dependency alone would not prove that the
  runtime host composes the Security adapter and policy/resource evaluators.
- The AP authorization port is synchronous while Security authorization is
  reactive. Any bridge must define bounded blocking or a properly asynchronous
  AP application contract; do not call `await().indefinitely()` on an event-loop
  thread.
- The AP authorization scope currently contains tenant, company, ledger and
  period selectors but does not itself carry the invoice resource identifier.
  The integration must define collection-vs-instance authorization and ensure
  resource checks occur before sensitive repository reads where required.
- Tenant scope and ledger authorization are separate checks. A verified tenant
  does not automatically authorize every company or ledger within that tenant.

## Required integration before re-enabling REST

1. Add a version-aligned Security SPI dependency only after the artifact is
   available to Finance builds and the host runtime can compose its implementation.
2. Implement a Finance adapter that maps Security's verified principal and
   tenant into AP context. Never parse JWTs or trust caller-supplied actor/tenant
   values in Finance.
3. Implement fail-closed AP authorization using concrete ledger/company
   resources and explicit operation semantics for REGISTER, READ, POST and
   CANCEL. Denial, missing evaluator and evaluator failure must not allow access.
4. Define authorization-before-read behavior for invoice identifiers and tenant
   predicates for every repository operation.
5. Move AP persistence mutations behind an atomic unit-of-work boundary. Review
   uniqueness races in register, optimistic concurrency/version checks for
   post/cancel, and audit/outbox persistence before enabling write routes.
6. Add integration tests with the real Security adapter proving cross-tenant
   denial, cross-ledger denial, missing-context denial, maker/checker where
   applicable, concurrent duplicate registration, and transaction rollback.
7. Re-enable each route only after its own authorization and persistence
   acceptance criteria pass.

## Scope of this milestone

The public AP REST routes return HTTP 501 until the above boundary is implemented.
The AP application service and its domain/repository contracts are not deleted or
rewritten; trusted internal callers can continue to compose them explicitly.
The adapter now provides an explicit deny-by-default context-provider bean so
missing Security composition does not leave CDI with an unsatisfied dependency.
