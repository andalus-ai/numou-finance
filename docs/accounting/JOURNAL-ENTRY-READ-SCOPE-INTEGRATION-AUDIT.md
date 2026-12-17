# Journal Entry Read Scope Integration Audit

## Status

Audit only. This change does not alter runtime behavior or claim that the REST read endpoints are fixed.

## Findings

The journal persistence boundary already has the correct production direction:

- `JournalEntryRepository` exposes scoped overloads accepting `TenantRef` and `LedgerId`.
- `PostgresJournalEntryRepository` implements those overloads with both `tenant_id = ?` and `ledger_id = ?` predicates.
- The PostgreSQL adapter deliberately rejects legacy unscoped `findAll()` and `findById(id)`.
- The in-memory adapter implements scoped reads, and its scope test covers cross-tenant and cross-ledger isolation.

However, `JournalEntryResource` still calls the unscoped methods for list and detail endpoints. The production REST read path therefore fails closed rather than leaking data, but it is unusable.

## Trusted context available today

Finance already has `RequestContextApProvider`, bridging Foundation's `RequestContextHolder` to AP's request-context port. It requires `tenantVerified()` and nonblank tenant and actor identifiers.

The shared `RequestContextHolder` exposes verified tenant, actor, correlation ID, and request ID. It does **not** expose a ledger ID or a verified ledger authorization decision.

The REST adapter must not treat an untrusted header/query parameter as proof of ledger authorization. It must also not silently default every request to `LedgerId.primary()`: principals may have access to multiple ledgers and a default can select the wrong ledger.

## Required design

Introduce an explicit journal read-scope boundary at the adapter/application edge. It must provide:

1. Tenant identity derived only from the verified authenticated request context.
2. An explicitly selected ledger.
3. An authorization decision proving that the authenticated principal may read that ledger within the verified tenant.
4. Fail-closed behavior when tenant verification, ledger selection, or ledger authorization is absent.
5. No tenant or ledger values accepted from the journal request body.

The ledger selector may eventually be carried in a trusted request-context extension or resolved from a request selector through an authorization port. The selector itself is not proof of authorization.

## Runtime change sequence

1. Establish the shared ledger-selection and authorization contract with the security/identity capability. Prefer a reusable contract over accounting-specific duplication.
2. Implement the Finance adapter bridge using that contract; do not add a second security system to Accounting.
3. Change `GET /api/v1/accounting/journal-entries` to call `findAll(tenant, ledger)`.
4. Change `GET /api/v1/accounting/journal-entries/{id}` to call `findById(tenant, ledger, id)`. Return 404 for records outside the resolved scope, avoiding cross-tenant existence disclosure.
5. Keep unscoped repository methods deprecated and disabled in production; remove them only after all consumers are migrated.
6. Apply the same resolved scope to journal read/export/report endpoints as they are audited. Do not broaden this work into unrelated posting-command authorization.

## Acceptance tests

- Missing or unverified tenant context is rejected before repository access.
- Missing ledger selection is rejected; there is no implicit primary-ledger fallback.
- A principal without access to a selected ledger is rejected before repository access.
- A tenant-A principal cannot list or fetch tenant-B records even if it knows the journal UUID.
- A principal authorized for ledger A cannot read ledger B in the same tenant.
- An unknown journal ID and an ID outside the resolved scope produce the same not-found response.
- Repository calls always use the scoped overloads.
- PostgreSQL SQL retains both tenant and ledger predicates.
- No unscoped PostgreSQL repository method is re-enabled.

## Non-goals

- No journal posting, approval, reversal, or persistence-schema changes.
- No new tenant identity model.
- No client-trusted ledger authorization claim.
- No duplicated identity, tenant membership, or access-control policy inside Finance.

## Verification

Documentation-only. No Java source, migration, Maven reactor, or runtime behavior is changed. Runtime implementation must include the acceptance tests above and pass the Finance CI reactor.
