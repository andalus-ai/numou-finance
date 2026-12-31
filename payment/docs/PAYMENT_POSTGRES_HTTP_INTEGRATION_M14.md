# Payment M14 — PostgreSQL HTTP Integration

## Scope

M14 exercises the versioned payment REST API against the real PostgreSQL application adapter and the production Flyway migrations. The tests run through Quarkus HTTP/CDI rather than invoking the resource directly.

Coverage added:

- Tenant-scoped payment creation and idempotent replay over HTTP.
- A semantic request change under the same idempotency key returns HTTP 409.
- The same idempotency key can be used independently by two synthetic tenant-principal contexts.
- A tenant cannot retrieve another tenant's payment (HTTP 404 within the selected tenant scope).
- A tenant assertion that differs from the selected principal context is rejected (HTTP 403).
- Refund creation and replay are idempotent; semantic key reuse conflicts (HTTP 409).
- PostgreSQL 16 is started by Testcontainers and the adapter's Flyway migrations are applied at Quarkus startup.

## Test identity boundary

The REST module uses a test-source-only CDI alternative, `PaymentTestPrincipalContext`, to synthesize a principal context from the test-only `X-Test-Principal-Tenant` header. This is a test selector, not authentication: it is deliberately controllable by the test HTTP client and must never be packaged in or enabled by a production runtime.

The tests disable the production `RequestSecurityFilter` prefix in the REST module's test configuration so they can isolate the payment HTTP/CDI/persistence composition. This suite does not verify OIDC/JWT authentication or the real Security request filter. It does verify that the payment tenant-authorization adapter compares the command's tenant assertion with the context supplied at its host boundary.

## Acceptance limits

- Run the REST module's Quarkus/Testcontainers suite in CI with Docker available.
- The repository-wide Finance build is currently blocked in `numou-accounting-application` test compilation: two anonymous `JournalEntryRepository` test doubles do not implement the newly required `findAll(TenantRef, LedgerId)` method. This is outside the payment module and is recorded as a separate build blocker.
- OIDC/JWT-to-`RequestSecurityFilter`-to-`CurrentPrincipalContextAdapter` end-to-end verification remains a separate security-host integration gate.
- No payment provider execution, settlement, or live-money readiness is claimed by this milestone.

## Runtime boundary

The production composition remains:

`PaymentV1Resource` → `PaymentApplicationPort` → `PostgresPaymentApplicationAdapter` → `PaymentTenantAuthorizationPort` → `NumouSecurityPaymentTenantAuthorizationAdapter` → `CurrentPrincipalContextPort`.

The client-supplied `X-Tenant-Id` is only an assertion and is compared against the host-supplied context; it is never used to construct the principal.


## M15 follow-up

M15 replaces the synthetic identity fixture and disabled request-filter boundary described above with signed Keycloak OIDC access tokens and the actual Numou Security adapter. See [PAYMENT_OIDC_AUTHENTICATED_RUNTIME_M15.md](PAYMENT_OIDC_AUTHENTICATED_RUNTIME_M15.md) for the updated end-to-end host test design.
