# Payment M15 — OIDC-authenticated PostgreSQL runtime

## Objective

Replace M14's synthetic test identity selector with the actual Numou Security HTTP authentication boundary. The payment HTTP tests now use signed OIDC access tokens issued by an isolated Keycloak realm, while persistence continues to use PostgreSQL 16 and the production Flyway migrations.

## Runtime under test

`Bearer access token`
→ Quarkus OIDC validation
→ Numou `RequestSecurityFilter`
→ `CurrentSecurity`
→ `CurrentPrincipalContextAdapter`
→ `NumouSecurityPaymentTenantAuthorizationAdapter`
→ `PostgresPaymentApplicationAdapter`
→ PostgreSQL.

The Security adapter is consumed through its public `CurrentPrincipalContextPort`; the payment module does not parse JWTs, trust identity headers, or create principals itself.

## Test environment

- PostgreSQL 16 Testcontainers instance for the payment adapter.
- Keycloak 26 Testcontainers instance with an imported isolated realm.
- Realm users `tenant-a` and `tenant-b` receive signed access tokens with the Security adapter's configured identity claims:
  - `numou_user_id`
  - `numou_tenant_id`
  - `numou_tenants`
- The Quarkus test profile enables the real protected prefix `/api/`, configures OIDC service mode, and does not disable `RequestSecurityFilter`.
- The test-only `PaymentTestPrincipalContext` CDI alternative has been deleted.

## HTTP acceptance coverage

- Valid signed token creates a payment through the REST/CDI/PostgreSQL graph.
- Same tenant and idempotency key replay the original payment.
- Same key with a different semantic request returns HTTP 409.
- Separate tenant tokens can use the same idempotency key without collision.
- Tenant B cannot read tenant A's payment.
- A tenant B token paired with an `X-Tenant-Id` assertion for tenant A is rejected by Security with HTTP 403.
- Signed token can create and replay a refund; semantic key reuse conflicts.
- Missing bearer token returns HTTP 401.
- A caller-supplied `X-Test-Principal-Tenant` header without a bearer token does not authenticate the request.

## Security boundary

The test realm's users and password grant are disposable test fixtures only. No production credential, signing key, token, or identity shortcut is introduced. The application relies on Quarkus OIDC for signature/issuer validation and Numou Security for principal construction and tenant resolution.

The test validates the real HTTP filter and adapter composition, not production identity-provider availability, key rotation, external realm provisioning, MFA policy, or deployment secret management. Those remain environment-level acceptance checks.

## Build and CI gate

The Finance repository's full Maven verify currently fails before payment modules are reached, in `numou-accounting-adapter` test compilation. `PostgresJournalPostingUnitOfWorkTest` references unresolved `fingerprintForTest(...)` and `reversalFingerprintForTest(...)` helpers. This unrelated reactor failure prevents the PR workflow from proving the new OIDC/Testcontainers suite. The payment module must still pass in CI after that blocker is resolved.

No local Maven or Docker test execution is claimed.


## M16 follow-up

M16 adds the production deployment configuration template and operational hardening contract, including OIDC issuer/audience expectations, secret handling, migration identity separation, outbox worker lifecycle, health/readiness acceptance gates, and observability/data-redaction requirements. See [PAYMENT_PRODUCTION_RUNTIME_M16.md](PAYMENT_PRODUCTION_RUNTIME_M16.md). These operational gates are documented, not represented as implemented health endpoints or automatic worker scheduling.
